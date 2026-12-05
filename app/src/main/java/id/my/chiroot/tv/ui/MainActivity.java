package id.my.chiroot.tv.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.auth.AuthManager;
import id.my.chiroot.tv.auth.Session;

/**
 * Chiroot TV shell — left nav rail (Songs / My Songs / Discover / Playlist /
 * Settings) + content container, per the approved UI reference board.
 *
 * <p>Works in two modes:</p>
 * <ul>
 *   <li>Signed in (QR/Google session) — account screens show real data;</li>
 *   <li>Guest — public catalog/playlists are browsable (RLS-enforced),
 *       account screens show the website's honest "need account" state.</li>
 * </ul>
 */
public class MainActivity extends AppCompatActivity {

    private static final int NAV_SONGS = 0;
    private static final int NAV_MY_SONGS = 1;
    private static final int NAV_DISCOVER = 2;
    private static final int NAV_PLAYLISTS = 3;
    private static final int NAV_SETTINGS = 4;

    private TextView[] navItems;
    private TextView profileInitial;
    private TextView profileName;
    private TextView profileSub;
    private int current = -1;
    private boolean showingDetail;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        navItems = new TextView[]{
                findViewById(R.id.nav_songs),
                findViewById(R.id.nav_my_songs),
                findViewById(R.id.nav_discover),
                findViewById(R.id.nav_playlists),
                findViewById(R.id.nav_settings),
        };
        profileInitial = findViewById(R.id.nav_profile_initial);
        profileName = findViewById(R.id.nav_profile_name);
        profileSub = findViewById(R.id.nav_profile_sub);

        for (int i = 0; i < navItems.length; i++) {
            final int index = i;
            navItems[i].setOnClickListener(v -> select(index));
        }
        findViewById(R.id.nav_profile).setOnClickListener(v -> {
            if (AuthManager.get(this).isSignedIn()) {
                select(NAV_SETTINGS);
            } else {
                goLogin();
            }
        });

        bindProfile();

        String openPlaylist = getIntent() != null
                ? getIntent().getStringExtra("open_playlist") : null;
        if (savedInstanceState == null) {
            if (openPlaylist != null && !openPlaylist.isEmpty()) {
                // Deep link: open the playlist grid, then its detail.
                select(NAV_PLAYLISTS);
                openPlaylistDetail(openPlaylist);
            } else {
                select(NAV_SONGS);
            }
        } else {
            current = savedInstanceState.getInt("current", NAV_SONGS);
            showingDetail = savedInstanceState.getBoolean("detail", false);
            highlight();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("current", current);
        outState.putBoolean("detail", showingDetail);
    }

    private void bindProfile() {
        Session session = AuthManager.get(this).current();
        if (session == null) {
            profileInitial.setText("T");
            profileName.setText(R.string.guest_label);
            profileSub.setText(R.string.action_sign_in);
        } else {
            String email = session.email == null ? "" : session.email;
            String label = email.isEmpty() ? session.userId : email;
            String initial = label.isEmpty() ? "?" : label.substring(0, 1).toUpperCase();
            profileInitial.setText(initial);
            profileName.setText(label);
            profileSub.setText(R.string.nav_settings);
        }
    }

    private Fragment createFragment(int index) {
        switch (index) {
            case NAV_MY_SONGS:
                return new MySongsFragment();
            case NAV_DISCOVER:
                return new DiscoverFragment();
            case NAV_PLAYLISTS:
                return new PlaylistsFragment();
            case NAV_SETTINGS:
                return new SettingsFragment();
            case NAV_SONGS:
            default:
                return new SongsFragment();
        }
    }

    public void select(int index) {
        showingDetail = false;
        current = index;
        getSupportFragmentManager().popBackStack();
        getSupportFragmentManager()
                .beginTransaction()
                .replace(R.id.main_container, createFragment(index))
                .commit();
        highlight();
    }

    private void highlight() {
        for (int i = 0; i < navItems.length; i++) {
            navItems[i].setSelected(i == current);
            if (i == current) {
                navItems[i].setTextColor(getResources().getColor(R.color.star_dark, null));
            } else {
                navItems[i].setTextColor(getResources().getColor(R.color.text_primary, null));
            }
        }
    }

    /** Playlists → "Saya" tab (from My Songs "Lihat Semua"). */
    public void selectPlaylistsMine() {
        showingDetail = false;
        current = NAV_PLAYLISTS;
        PlaylistsFragment fragment = new PlaylistsFragment();
        Bundle args = new Bundle();
        args.putString("tab", "mine");
        fragment.setArguments(args);
        getSupportFragmentManager().popBackStack();
        getSupportFragmentManager()
                .beginTransaction()
                .replace(R.id.main_container, fragment)
                .commit();
        highlight();
    }

    /** My Songs → Liked / Uploads list (SongsFragment modes). */
    public void openSongsMode(String mode) {
        showingDetail = false;
        // Nav highlight stays on My Songs (the source tab).
        getSupportFragmentManager().popBackStack();
        getSupportFragmentManager()
                .beginTransaction()
                .replace(R.id.main_container, SongsFragment.newInstance(mode))
                .addToBackStack("songs-mode")
                .commit();
    }

    public void openPlaylistDetail(String playlistId) {
        showingDetail = true;
        getSupportFragmentManager()
                .beginTransaction()
                .replace(R.id.main_container,
                        PlaylistDetailFragment.newInstance(playlistId))
                .addToBackStack("playlist-detail")
                .commit();
    }

    public void closePlaylistDetail() {
        showingDetail = false;
        getSupportFragmentManager().popBackStack();
    }

    public void goLogin() {
        startActivity(new Intent(this, LoginActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        finish();
    }

    public void logoutToLogin() {
        AuthManager.get(this).logout(this::goLogin);
    }

    @Override
    public void onBackPressed() {
        if (showingDetail || getSupportFragmentManager().getBackStackEntryCount() > 0) {
            showingDetail = false;
            getSupportFragmentManager().popBackStack();
            return;
        }
        if (current != NAV_SONGS) {
            select(NAV_SONGS);
            return;
        }
        super.onBackPressed();
    }
}
