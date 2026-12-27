package de.lauftakt.test;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.Locale;

/** Sprachansagen; die Musik wird währenddessen nur leiser. */
final class Speaker {
    private final AudioManager audio;
    private final AudioFocusRequest focus;
    private final TextToSpeech tts;
    private volatile boolean ready;

    Speaker(Context context) {
        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
        audio = context.getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attributes)
                .build();
        tts = new TextToSpeech(context, this::onInit);
        tts.setAudioAttributes(attributes);
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String id) {}

            @Override
            public void onDone(String id) {
                audio.abandonAudioFocusRequest(focus);
            }

            @Override
            public void onError(String id) {
                audio.abandonAudioFocusRequest(focus);
            }
        });
    }

    // Der Rückruf kommt erst nach dem Konstruktor auf dem Main-Thread an.
    private void onInit(int result) {
        if (result == TextToSpeech.SUCCESS && tts != null) {
            ready = tts.setLanguage(Locale.GERMAN) >= TextToSpeech.LANG_AVAILABLE;
        }
    }

    boolean ready() {
        return ready;
    }

    void say(String text) {
        if (!ready) {
            return;
        }
        audio.requestAudioFocus(focus);
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ansage") != TextToSpeech.SUCCESS) {
            audio.abandonAudioFocusRequest(focus);
        }
    }

    void shutdown() {
        tts.shutdown();
        audio.abandonAudioFocusRequest(focus);
    }
}
