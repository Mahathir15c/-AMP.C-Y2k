package com.aura.player;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** 12.6: receives ampc://tidal/callback from the browser, then returns to the app. */
public class TidalRedirect extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Tidal.finish(getApplicationContext(), getIntent().getData());
        Intent back = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (back != null) {
            startActivity(back);
        }
        finish();
    }
}
