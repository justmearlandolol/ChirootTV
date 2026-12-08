package id.my.chiroot.tv.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Outline;
import android.os.Bundle;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.auth.AuthManager;
import id.my.chiroot.tv.auth.Session;
import id.my.chiroot.tv.data.ChirootApi;
import id.my.chiroot.tv.data.ProfileInfo;
import id.my.chiroot.tv.player.MusicPlayerManager;
import id.my.chiroot.tv.player.PlaybackState;
import id.my.chiroot.tv.util.CoverLoader;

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

    // --- Collapsible rail (session-scoped, owner requirement) ----------
    private View navRail;
    private View railToggle;
    private TextView navLogoBrand;
    private LinearLayout navProfileTexts;
    private LinearLayout navProfileRow;
    private ImageView profileAvatar;
    private String[] navLabels;
    /** Remembered for the whole app session (static survives navigation). */
    private static boolean railExpanded = true;

    // --- Mini-player (Milestone D) ---------------------------------------
    private View miniPlayer;
    private ImageView miniArt;
    private TextView miniTitle;
    private TextView miniArtist;
    private android.widget.SeekBar miniProgress;
    private android.widget.ImageButton miniPlayPause;
    private final android.os.Handler miniTick = new android.os.Handler(
            android.os.Looper.getMainLooper());
    private final MusicPlayerManager.Listener miniListener = this::renderMini;
    private final Runnable miniTicker = new Runnable() {
        @Override
        public void run() {
            PlaybackState st =
                    MusicPlayerManager.get(MainActivity.this).getState();
            if (st.isActive()) {
                // CI reads real position/status from logcat (uiautomator
                // cannot dump a hierarchy whose text changes every tick).
                android.util.Log.d("PlaybackTick",
                        "pos=" + (st.positionMs / 1000)
                                + " status=" + st.status
                                + " qsize=" + st.queueSize
                                + " title=" + st.title);
            }
            renderMini(st);
            miniTick.postDelayed(this, 1000);
        }
    };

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
        navRail = findViewById(R.id.nav_rail);
        railToggle = findViewById(R.id.nav_rail_toggle);
        navLogoBrand = findViewById(R.id.nav_logo_brand);
        navProfileTexts = findViewById(R.id.nav_profile_texts);
        navProfileRow = findViewById(R.id.nav_profile);
        profileAvatar = findViewById(R.id.nav_profile_avatar);

        navLabels = new String[navItems.length];
        for (int i = 0; i < navItems.length; i++) {
            navLabels[i] = navItems[i].getText().toString();
        }
        railToggle.setOnClickListener(v -> setRailExpanded(!railExpanded));
        // Circular crop for the real avatar (default initial stays beneath).
        profileAvatar.setClipToOutline(true);
        profileAvatar.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setOval(0, 0, v.getWidth(), v.getHeight());
            }
        });
        applyRail(railExpanded, false);
        // The top-level hamburger is the only focusable rail affordance when
        // hidden; never leave focus in a GONE sidebar.
        navRail.post(() -> {
            if (railExpanded) {
                navItems[0].requestFocus();
            } else {
                railToggle.requestFocus();
            }
        });

        // Mini-player (persistent, bottom of the content column).
        miniPlayer = findViewById(R.id.mini_player);
        miniArt = findViewById(R.id.mini_art);
        miniTitle = findViewById(R.id.mini_title);
        miniArtist = findViewById(R.id.mini_artist);
        miniProgress = findViewById(R.id.mini_progress);
        miniPlayPause = findViewById(R.id.mini_play_pause);
        miniPlayPause.setOnClickListener(v ->
                MusicPlayerManager.get(this).togglePlayPause());
        View miniOpen = findViewById(R.id.mini_open);
        miniOpen.setOnClickListener(v -> NowPlayingActivity.open(this));
        // Milestone E: dedicated queue screen from the mini-player.
        View miniQueue = findViewById(R.id.mini_queue);
        miniQueue.setOnClickListener(v -> QueueActivity.open(this));
        // D-pad loop: rail footer ↔ mini-player (explicit, deterministic).
        miniPlayPause.setNextFocusUpId(R.id.nav_profile);
        miniQueue.setNextFocusUpId(R.id.nav_profile);
        miniOpen.setNextFocusUpId(R.id.nav_profile);
        miniPlayPause.setNextFocusRightId(R.id.mini_queue);
        miniQueue.setNextFocusLeftId(R.id.mini_play_pause);
        miniQueue.setNextFocusRightId(R.id.mini_open);
        miniOpen.setNextFocusLeftId(R.id.mini_queue);

        for (int i = 0; i < navItems.length; i++) {
            final int index = i;
            navItems[i].setOnClickListener(v -> select(index));
        }
        navProfileRow.setOnClickListener(v -> {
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

    /**
     * Footer identity from real backend data only (owner requirement):
     * profiles.display_name → auth user_metadata → "Chiroot User" fallback.
     * A full Gmail address is NEVER the primary profile name.
     */
    @Override
    protected void onStart() {
        super.onStart();
        MusicPlayerManager.get(this).addListener(miniListener);
        miniTick.post(miniTicker);
    }

    @Override
    protected void onStop() {
        MusicPlayerManager.get(this).removeListener(miniListener);
        miniTick.removeCallbacks(miniTicker);
        super.onStop();
    }

    /** Renders the real player state into the mini-player (GONE when idle). */
    // Dedupe caches (identical setText/setImageResource every tick fires
    // accessibility events → uiautomator "could not get idle state").
    private String lastMiniTitle;
    private String lastMiniArtist;
    private String lastMiniArtwork;
    private int lastMiniProgress = -1;
    private boolean lastMiniPlaying;

    private void renderMini(PlaybackState s) {
        if (miniPlayer == null) {
            return;
        }
        if (s == null || !s.isActive()) {
            if (miniPlayer.getVisibility() != View.GONE) {
                miniPlayer.setVisibility(View.GONE);
            }
            lastMiniTitle = null;
            lastMiniArtist = null;
            lastMiniArtwork = null;
            lastMiniProgress = -1;
            return;
        }
        miniPlayer.setVisibility(View.VISIBLE);
        if (!s.title.equals(lastMiniTitle)) {
            lastMiniTitle = s.title;
            miniTitle.setText(s.title);
        }
        String artist = s.artist == null ? "" : s.artist;
        if (!artist.equals(lastMiniArtist)) {
            lastMiniArtist = artist;
            miniArtist.setText(artist);
        }
        String artwork = s.artworkUrl == null ? "" : s.artworkUrl;
        if (!artwork.equals(lastMiniArtwork)) {
            lastMiniArtwork = artwork;
            if (!artwork.isEmpty()) {
                CoverLoader.load(artwork, miniArt);
            } else {
                miniArt.setImageResource(R.mipmap.ic_launcher);
            }
        }
        int p = s.durationMs > 0
                ? (int) (s.positionMs * 1000 / s.durationMs) : 0;
        p = Math.max(0, Math.min(1000, p));
        if (p != lastMiniProgress) {
            lastMiniProgress = p;
            miniProgress.setProgress(p);
        }
        boolean playing = s.status == PlaybackState.Status.PLAYING
                || s.status == PlaybackState.Status.BUFFERING;
        if (playing != lastMiniPlaying) {
            lastMiniPlaying = playing;
            miniPlayPause.setImageResource(playing
                    ? android.R.drawable.ic_media_pause
                    : android.R.drawable.ic_media_play);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Returning from background after a long period: refresh an
        // expiring token now so the next load never sees Expired JWT.
        AuthManager.get(this).ensureFreshToken((fresh, error) -> {
            // Fire-and-forget warm-up; loads re-check before requesting.
        });
    }

    private void bindProfile() {
        String fallback = getString(R.string.chiroot_user_fallback);
        AuthManager.get(this).ensureFreshToken((fresh, error) -> {
            if (isFinishing()) {
                return;
            }
            if (fresh == null) {
                profileInitial.setText("T");
                profileName.setText(R.string.guest_label);
                profileSub.setText(R.string.action_sign_in);
                profileAvatar.setImageDrawable(null);
                return;
            }
            bindProfileWithSession(fresh, fallback);
        });
    }

    private void bindProfileWithSession(final Session session,
                                        final String fallback) {
        // Instant honest fallback while both profile fetches run — never email.
        profileInitial.setText("C");
        profileName.setText(fallback);
        profileSub.setText(R.string.nav_settings);
        profileAvatar.setImageDrawable(null);

        final String[] displayName = {null};
        final String[] pfp = {null};
        final org.json.JSONObject[] metadata = {null};
        final java.util.concurrent.atomic.AtomicInteger pending =
                new java.util.concurrent.atomic.AtomicInteger(2);
        final Runnable compose = () -> {
            if (pending.decrementAndGet() != 0) {
                return;
            }
            String name = ProfileInfo.resolveName(displayName[0], metadata[0], fallback);
            String avatar = ProfileInfo.resolveAvatar(pfp[0], metadata[0]);
            profileName.setText(name);
            profileInitial.setText(ProfileInfo.initial(name));
            if (avatar != null) {
                CoverLoader.loadAvatar(avatar, profileAvatar);
            } else {
                profileAvatar.setImageDrawable(null);
            }
        };
        ChirootApi.fetchProfile(session.userId, session.accessToken, (row, message) -> {
            if (row != null) {
                displayName[0] = row.optString("display_name", "");
                pfp[0] = row.optString("pfp", "");
            }
            compose.run();
        });
        ChirootApi.fetchAuthUser(session.accessToken, (row, message) -> {
            if (row != null) {
                metadata[0] = row.optJSONObject("user_metadata");
            }
            compose.run();
        });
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
            boolean selected = i == current;
            navItems[i].setSelected(selected);
            int color = getResources().getColor(
                    selected ? R.color.star_dark : R.color.text_primary, null);
            navItems[i].setTextColor(color);
            // Collapsed rail shows icons only — recolor the active icon
            // (lime) so the selected tab stays identifiable (owner req).
            navItems[i].setCompoundDrawableTintList(ColorStateList.valueOf(color));
        }
    }

    // --- Collapsible sidebar ---------------------------------------------

    private void setRailExpanded(boolean expanded) {
        if (expanded == railExpanded) {
            return;
        }
        // Move focus before hiding the rail. The hamburger is a top-level
        // view, so it survives this layout change and keeps D-pad focus.
        if (!expanded && isInRail(getCurrentFocus())) {
            railToggle.requestFocus();
        }
        railExpanded = expanded;
        applyRail(expanded, true);
    }

    private boolean isInRail(View view) {
        View currentView = view;
        while (currentView != null) {
            if (currentView == navRail) {
                return true;
            }
            currentView = currentView.getParent() instanceof View
                    ? (View) currentView.getParent() : null;
        }
        return false;
    }

    /** Applies a full rail hide/show without touching player ownership. */
    private void applyRail(final boolean expanded, boolean animate) {
        if (expanded) {
            navRail.setVisibility(View.VISIBLE);
            restoreRailLabels();
        } else {
            hideRailLabels();
        }
        final LinearLayout.LayoutParams lp =
                (LinearLayout.LayoutParams) navRail.getLayoutParams();
        final int targetW = dp(expanded ? 216 : 0);
        if (!animate) {
            lp.width = targetW;
            navRail.setLayoutParams(lp);
            navRail.setVisibility(expanded ? View.VISIBLE : View.GONE);
            return;
        }
        final int startW = Math.max(0, lp.width);
        ValueAnimator anim = ValueAnimator.ofInt(startW, targetW);
        anim.setDuration(220);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            lp.width = (int) a.getAnimatedValue();
            navRail.setLayoutParams(lp);
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (!expanded) {
                    // Removing the rail releases its background and lets the
                    // content column use the whole width.
                    navRail.setVisibility(View.GONE);
                }
                if (getCurrentFocus() == null || !expanded) {
                    railToggle.requestFocus();
                }
            }
        });
        anim.start();
    }

    /** Collapsed: icons only, centered — no text labels anywhere. */
    private void hideRailLabels() {
        for (int i = 0; i < navItems.length; i++) {
            navItems[i].setText("");
            navItems[i].setGravity(android.view.Gravity.CENTER);
        }
        navLogoBrand.setVisibility(View.GONE);
        navProfileTexts.setVisibility(View.GONE);
        LinearLayout.LayoutParams footLp =
                (LinearLayout.LayoutParams) navProfileRow.getLayoutParams();
        footLp.gravity = android.view.Gravity.CENTER;
        navProfileRow.setLayoutParams(footLp);
    }

    /** Expanded: labels + original layout restored. */
    private void restoreRailLabels() {
        for (int i = 0; i < navItems.length; i++) {
            navItems[i].setText(navLabels[i]);
            navItems[i].setGravity(android.view.Gravity.CENTER_VERTICAL);
        }
        navLogoBrand.setVisibility(View.VISIBLE);
        navProfileTexts.setVisibility(View.VISIBLE);
        LinearLayout.LayoutParams footLp =
                (LinearLayout.LayoutParams) navProfileRow.getLayoutParams();
        footLp.gravity = android.view.Gravity.CENTER_VERTICAL;
        navProfileRow.setLayoutParams(footLp);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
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
