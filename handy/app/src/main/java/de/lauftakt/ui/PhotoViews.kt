package de.lauftakt.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.lauftakt.photo.Photo
import de.lauftakt.tr

/** Urkunden, Siegerfotos und was es unterwegs zu sehen gab. */
@Composable
internal fun PhotoPanel(runId: Long, photos: List<Photo>, captions: Map<Photo, String>, actions: AppActions, /** Nur ansehen. */ readOnly: Boolean = false) {
    if (readOnly && photos.isEmpty()) return
    var shown by rememberSaveable(runId) { mutableStateOf<Int?>(null) }
    val picker = rememberLauncherForActivityResult(PickMultipleVisualMedia(Photo.MAX_PER_RUN)) { uris: List<Uri> -> if (uris.isNotEmpty()) actions.addPhotos(runId, uris) }
    Panel {
        Text(tr("Bilder", "Pictures"), style = MaterialTheme.typography.titleMedium)
        if (photos.isEmpty()) Label(tr("Etwa Urkunde, Siegerfoto oder was es unterwegs zu sehen gab. Teilst du den Lauf, sind sie dort auch zu sehen.", "Such as a certificate, a winner’s photo or what you saw along the way. If you share the run, they can be seen there too."))
        else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            photos.forEachIndexed { i, photo ->
                Column(Modifier.width(112.dp), Arrangement.spacedBy(4.dp)) {
                    Picture(
                        photo, THUMB_PX, actions, ContentScale.Crop,
                        Modifier.size(112.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .clickable { shown = i }.semantics { contentDescription = tr("Bild ${i + 1} von ${photos.size}", "Picture ${i + 1} of ${photos.size}") },
                    )
                    captions[photo]?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
        if (!readOnly) FilledTonalButton({ picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }, enabled = photos.size < Photo.MAX_PER_RUN) { Text(tr("Bilder hinzufügen", "Add pictures")) }
    }
    val first = shown
    LaunchedEffect(photos.isEmpty()) { if (photos.isEmpty()) shown = null }
    if (first != null && photos.isNotEmpty()) Dialog({ shown = null }, DialogProperties(usePlatformDefaultWidth = false)) { PhotoViewer(photos, captions, first, actions, readOnly) { shown = null } }
}

/** Alle Bilder des Laufs über den ganzen Bildschirm, zum Wischen und Vergrößern. */
@Composable
internal fun PhotoViewer(photos: List<Photo>, captions: Map<Photo, String>, first: Int, actions: AppActions, readOnly: Boolean = false, onClose: () -> Unit) {
    val pager = rememberPagerState(first.coerceIn(photos.indices)) { photos.size }
    var asking by remember { mutableStateOf(false) }
    var zoomed by remember { mutableStateOf(false) }
    val current = photos[pager.currentPage.coerceIn(photos.indices)]
    var editing by rememberSaveable(current.id) { mutableStateOf(false) }
    LaunchedEffect(current) { zoomed = false }
    BackHandler(editing) { editing = false }
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        // Oben, damit die Tastatur das Feld nicht verdeckt.
        if (editing) CaptionEditor(captions[current].orEmpty(), { actions.describePhoto(current, it) }) { editing = false }
        // Vergrößert verschiebt Wischen das Bild, statt zu blättern.
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), userScrollEnabled = !zoomed && !editing, key = { photos[it].id }) { page ->
            Zoomable(page == pager.currentPage, { zoomed = it }) {
                Picture(
                    photos[page], Photo.MAX_SIDE, actions, ContentScale.Fit,
                    Modifier.fillMaxSize().semantics { contentDescription = tr("Bild ${page + 1} von ${photos.size}, groß", "Picture ${page + 1} of ${photos.size}, large") },
                )
            }
        }
        if (!editing) captions[current]?.let { Text(it, Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 16.dp, vertical = 8.dp), color = Color.White, textAlign = TextAlign.Center) }
        if (!editing) Row(Modifier.fillMaxWidth().padding(8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            TextButton(onClose) { Text(tr("Schließen", "Close"), color = Color.White) }
            Text("${photos.indexOf(current) + 1} / ${photos.size}", color = Color.White)
            if (!readOnly) TextButton({ editing = true }) { Text(tr("Beschreiben", "Describe"), color = Color.White) }
            if (!readOnly) TextButton({ asking = true }) { Text(tr("Löschen", "Delete"), color = Color.White) }
        }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(tr("Bild löschen?", "Delete picture?")) },
        text = { Text(tr("Es verschwindet auch auf dem Server. In deiner Galerie bleibt das Original.", "It is also removed from the server. The original stays in your gallery.")) },
        confirmButton = {
            TextButton({
                asking = false
                actions.deletePhoto(current)
            }) { Text(tr("Bild löschen", "Delete picture"), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton({ asking = false }) { Text(tr("Abbrechen", "Cancel")) } },
    )
}

@Composable
private fun CaptionEditor(caption: String, onSave: (String) -> Unit, onClose: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(caption) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                text, { if (it.length <= Photo.MAX_CAPTION) text = it }, Modifier.fillMaxWidth().focusRequester(focus), label = { Text(tr("Beschreibung", "Description")) }, maxLines = 4,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({
                    if (text.trim() != caption) onSave(text)
                    onClose()
                }) { Text(tr("Speichern", "Save")) }
                TextButton(onClose) { Text(tr("Abbrechen", "Cancel")) }
            }
        }
    }
}

/** Vergrößern mit zwei Fingern oder doppeltem Tippen. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Zoomable(active: Boolean, onZoom: (Boolean) -> Unit, content: @Composable () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    fun set(newScale: Float, move: Offset) {
        scale = newScale.coerceIn(1f, 6f)
        // Nicht über den Rand hinaus schieben.
        val x = size.width * (scale - 1) / 2
        val y = size.height * (scale - 1) / 2
        offset = (offset + move).let { Offset(it.x.coerceIn(-x, x), it.y.coerceIn(-y, y)) }
        onZoom(scale > 1f)
    }
    val gestures = rememberTransformableState { zoom, pan, _ -> set(scale * zoom, pan) }
    LaunchedEffect(active) { if (!active) { scale = 1f; offset = Offset.Zero } }
    Box(
        Modifier.fillMaxSize().clipToBounds().onSizeChanged { size = it }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { set(if (scale > 1f) 1f else 3f, Offset.Zero) }) }
            .transformable(gestures, canPan = { scale > 1f })
            .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
    ) { content() }
}

@Composable
private fun Picture(photo: Photo, side: Int, actions: AppActions, fit: ContentScale, modifier: Modifier) {
    var image by remember(photo) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(photo) { image = actions.photo(photo, side) }
    val loaded = image
    if (loaded == null) Box(modifier) else Image(loaded, null, modifier, contentScale = fit)
}

private const val THUMB_PX = 400
