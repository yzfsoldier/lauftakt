package de.lauftakt.test;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Merkt sich den letzten Absturz, damit die App ihn beim nächsten Start anzeigen kann. */
final class CrashLog {
    private CrashLog() {}

    private static File file(Context context) {
        return new File(context.getFilesDir(), "absturz.txt");
    }

    static void install(Context context) {
        File target = file(context);
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                Files.write(target.toPath(), Log.getStackTraceString(error).getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // Der ursprüngliche Absturz ist wichtiger als das Protokoll.
            }
            if (previous != null) {
                previous.uncaughtException(thread, error);
            }
        });
    }

    /** Liefert den letzten Absturz und löscht ihn, oder einen leeren Text. */
    static String take(Context context) {
        File source = file(context);
        if (!source.exists()) {
            return "";
        }
        try {
            String text = new String(Files.readAllBytes(source.toPath()), StandardCharsets.UTF_8);
            source.delete();
            return text;
        } catch (IOException e) {
            return "";
        }
    }
}
