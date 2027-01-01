package de.lauftakt.server

import de.lauftakt.Lang

/** Inhalt einer Mail, aus dem die reine und die gestaltete Fassung entstehen. Alle Texte sind unformatiert. */
data class Letter(
    val subject: String, val greeting: String, /** Endet vor [link] mit Doppelpunkt oder Punkt. */ val intro: String,
    /** Beschriftung und Adresse des Knopfs. */ val link: Pair<String, String>? = null, val notes: List<String> = emptyList(),
) {
    fun text(origin: String): String =
        (listOf(greeting, intro) + listOfNotNull(link?.second) + notes).joinToString("\n\n", postfix = "\n\n-- \nLauftakt, $origin\n")

    /**
     * Farben und Formen wie web/src/app.css. Mailprogramme verstehen nur einen Teil von HTML: daher Tabellen, Angaben direkt
     * an den Elementen und helle Farben als Vorgabe. Das Logo liegt der Mail bei, nichts wird aus dem Netz geladen.
     */
    fun html(origin: String): String {
        val font = "font-family:system-ui,-apple-system,'Segoe UI',Roboto,Helvetica,Arial,sans-serif"
        fun paragraph(text: String, style: String, css: String = "ink") = """<p class="$css" style="margin:0 0 16px;$font;$style">${escape(text)}</p>"""
        val button = link?.let { (label, url) ->
            """<table role="presentation" cellpadding="0" cellspacing="0" border="0" style="margin:8px 0 24px"><tr><td class="button" bgcolor="#b53a20" style="border-radius:24px;background:#b53a20">
<a class="button" href="${escape(url)}" style="display:inline-block;padding:13px 24px;border-radius:24px;$font;font-size:16px;line-height:22px;font-weight:600;color:#ffffff;text-decoration:none">${escape(label)}</a></td></tr></table>"""
        }.orEmpty()
        // Falls der Knopf nicht geht, lässt sich die Adresse kopieren.
        val address = link?.let { (_, url) ->
            """<p class="soft line" style="margin:24px 0 0;padding-top:16px;border-top:1px solid #d5d1ca;$font;font-size:13px;line-height:19px;color:#565c61;word-break:break-all"><a class="soft" href="${escape(url)}" style="color:#565c61">${escape(url)}</a></p>"""
        }.orEmpty()
        return """<!DOCTYPE html>
<html lang="${Lang.current.code}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width">
<meta name="color-scheme" content="light dark">
<meta name="supported-color-schemes" content="light dark">
<title>${escape(subject)}</title>
<style>
:root { color-scheme: light dark; }
@media (prefers-color-scheme: dark) {
.ground { background: #121517 !important; }
.panel { background: #1d2225 !important; }
.ink { color: #f0f1f2 !important; }
.soft { color: #aeb5ba !important; }
.line { border-color: #3b4247 !important; }
.button { background: #ff8a6b !important; color: #4a1204 !important; }
}
</style>
</head>
<body class="ground" style="margin:0;padding:0;background:#f7f5f2">
<table role="presentation" class="ground" width="100%" cellpadding="0" cellspacing="0" border="0" bgcolor="#f7f5f2" style="background:#f7f5f2"><tr><td align="center" style="padding:32px 16px">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" style="max-width:520px">
<tr><td style="padding:0 8px 20px"><table role="presentation" cellpadding="0" cellspacing="0" border="0"><tr>
<td><img src="cid:$LOGO" width="32" height="32" alt="" style="display:block;border:0"></td>
<td class="ink" style="padding-left:10px;$font;font-size:18px;font-weight:700;color:#1b1d1f">Lauftakt</td></tr></table></td></tr>
<tr><td class="panel" align="left" bgcolor="#ffffff" style="padding:28px 24px;border-radius:20px;background:#ffffff">
<h1 class="ink" style="margin:0 0 20px;$font;font-size:24px;line-height:30px;font-weight:700;color:#1b1d1f">${escape(subject)}</h1>
${paragraph(greeting, "font-size:16px;line-height:24px;color:#1b1d1f")}
${paragraph(intro, "font-size:16px;line-height:24px;color:#1b1d1f")}
$button
${notes.joinToString("\n") { paragraph(it, "font-size:15px;line-height:22px;color:#565c61", "soft") }}
$address
</td></tr>
<tr><td class="soft" align="left" style="padding:20px 8px 0;$font;font-size:13px;line-height:19px;color:#565c61">Lauftakt · <a class="soft" href="${escape(origin)}" style="color:#565c61">${escape(origin.substringAfter("://"))}</a></td></tr>
</table>
</td></tr></table>
</body>
</html>
"""
    }

    companion object {
        /** Kennung des beigelegten Logos. */
        const val LOGO = "logo@lauftakt"

        /** Namen stammen von Nutzern und dürfen kein HTML einschleusen. */
        private fun escape(text: String) =
            text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
    }
}
