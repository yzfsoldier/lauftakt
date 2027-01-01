package de.lauftakt;

import android.app.Application;
import android.content.res.Configuration;

public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        CrashLog.install(this);
        // Vor allem anderen, denn danach gelten nur noch die neuen Namen.
        FileMigration.run(this);
        new Settings(this).applyLanguage();
    }

    /** Die Sprache des Handys kann sich ändern, während die App im Hintergrund wartet. */
    @Override
    public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        new Settings(this).applyLanguage();
    }
}
