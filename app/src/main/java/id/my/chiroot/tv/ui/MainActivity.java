package id.my.chiroot.tv.ui;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.auth.AuthManager;
import id.my.chiroot.tv.auth.Session;

/**
 * Post-login home — minimal placeholder for milestone A+B that proves
 * session restore + logout end-to-end. The full Chiroot TV shell (left
 * nav rail, Songs / My Songs / Discover / Playlist / Settings, mini
 * player) replaces this screen in milestone C.
 */
public class MainActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        AuthManager auth = AuthManager.get(this);
        Session session = auth.current();
        if (session == null) {
            // Should not happen (splash gates), but never show a ghost screen.
            goLogin();
            return;
        }

        TextView email = findViewById(R.id.main_email);
        email.setText(session.email.isEmpty() ? session.userId : session.email);

        Button logout = findViewById(R.id.main_logout);
        logout.setOnClickListener(v -> auth.logout(this::goLogin));
    }

    private void goLogin() {
        startActivity(new Intent(this, LoginActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        finish();
    }
}
