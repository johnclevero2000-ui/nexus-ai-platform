package com.nexus.os.target;

import android.app.Activity;
import android.os.Bundle;

/** Aviso que tapa solo una parte de la pantalla: debajo sigue a la vista la ventana anterior. */
public class DialogActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle(" ");
        setContentView(new TargetActivity.Painted(this));
    }
}
