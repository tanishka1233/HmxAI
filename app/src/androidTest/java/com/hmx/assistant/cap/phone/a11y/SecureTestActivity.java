package com.hmx.assistant.cap.phone.a11y;

import android.app.Activity;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.TextView;

/**
 * Pages with anti-screenshot flag: The virtual screen is painted black, but the accessibility tree is still readable.
 * The test page APK runs in the test package's own process and does not come with the Kotlin standard library, so it is written with Java.
 */
public class SecureTestActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        TextView text = new TextView(this);
        text.setText("secure page");
        text.setTextSize(32f);
        setContentView(text);
    }
}
