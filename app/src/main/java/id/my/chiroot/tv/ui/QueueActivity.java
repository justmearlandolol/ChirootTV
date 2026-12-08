package id.my.chiroot.tv.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.player.MusicPlayerManager;
import id.my.chiroot.tv.player.PlaybackState;
import id.my.chiroot.tv.player.QueueEntry;
import id.my.chiroot.tv.ui.adapters.QueueAdapter;
import id.my.chiroot.tv.util.CoverLoader;

/**
 * Milestone E — dedicated queue screen (Chiroot dark theme, lime accent).
 *
 * <p>Sections: A) Now Playing header (artwork/title/artist/indicator),
 * B) Next Up list (upcoming only — the current slot can never be targeted
 * by remove/reorder), C) action rail on the left (play selected / reorder
 * mode / move up / move down / remove / clear-with-confirmation).</p>
 *
 * <p>D-pad contract: UP/DOWN = queue rows (or rail buttons while the rail
 * is focused), LEFT = from row to rail, RIGHT = back to the focused row,
 * ENTER = activate, BACK = cancel reorder mode first, then close.
 * Renders ONLY {@link PlaybackState} from {@link MusicPlayerManager} —
 * every mutation goes through the manager so the Media3 timeline and this
 * screen always agree.</p>
 */
public class QueueActivity extends AppCompatActivity {

    private static final String TAG = "QueueScreen";

    /** Open the queue screen; honest toast when nothing is loaded. */
    public static void open(Context context) {
        if (MusicPlayerManager.get(context).getState().isActive()) {
            context.startActivity(new Intent(context, QueueActivity.class));
        } else {
            Toast.makeText(context, R.string.playback_idle,
                    Toast.LENGTH_SHORT).show();
        }
    }

    private MusicPlayerManager manager;
    private ImageView npArt;
    private TextView npTitle;
    private TextView npArtist;
    private TextView npState;
    private TextView summary;
    private TextView empty;
    private TextView reorderHint;
    private RecyclerView list;
    private View actPlay;
    private View actReorder;
    private View actUp;
    private View actDown;
    private View actRemove;
    private View actClear;
    private View closeBtn;

    private QueueAdapter adapter;

    private String selectedEntryId;
    private boolean reorderMode;
    private int reorderOriginalPos = -1;
    private boolean clearDialogShowing;
    private boolean closedLogged;

    private final Handler tick = new Handler(Looper.getMainLooper());
    private long lastRevision = -1;

    private final MusicPlayerManager.Listener stateListener = this::render;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            PlaybackState st = manager.getState();
            render(st);
            if (st.isActive()) {
                // Same contract as NowPlayingActivity's ticker; cqsize is the
                // REAL Media3 timeline size (must equal qsize = QueueManager).
                android.util.Log.d("PlaybackTick",
                        "pos=" + (st.positionMs / 1000)
                                + " status=" + st.status
                                + " cqsize=" + manager.getTimelineCount()
                                + " qsize=" + st.queueSize
                                + " title=" + st.title);
            }
            tick.postDelayed(this, 500);
        }
    };

    private final QueueAdapter.Listener rowListener = new QueueAdapter.Listener() {
        @Override
        public void onRowFocus(String entryId) {
            selectedEntryId = entryId;
            updateActions();
        }

        @Override
        public void onRowPlay(String entryId) {
            if (manager.seekToQueueEntry(entryId)) {
                android.util.Log.d(TAG, "play entry=" + entryId);
            }
        }

        @Override
        public void onRowMove(String entryId, int delta) {
            if (!reorderMode) {
                return;
            }
            if (manager.moveQueueEntry(entryId, delta)) {
                android.util.Log.d(TAG, "moved entry=" + entryId
                        + " delta=" + delta
                        + " pos=" + manager.getQueueEntryIds().indexOf(entryId));
                // revision change triggers rebuild in render(); keep focus
                // on the entry that physically moved.
                focusEntry(entryId);
            } else {
                android.util.Log.d(TAG, "move blocked entry=" + entryId
                        + " delta=" + delta);
            }
        }

        @Override
        public void onRowConfirm(String entryId) {
            if (!reorderMode) {
                return;
            }
            reorderMode = false;
            reorderOriginalPos = -1;
            reorderHint.setVisibility(View.GONE);
            android.util.Log.d(TAG, "reorder confirmed entry=" + entryId);
            rebuild(manager.getState(), true);
            focusEntry(entryId);
        }

        @Override
        public void onRowLeft() {
            focusRail();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_queue);
        manager = MusicPlayerManager.get(this);

        npArt = findViewById(R.id.queue_np_art);
        npTitle = findViewById(R.id.queue_np_title);
        npArtist = findViewById(R.id.queue_np_artist);
        npState = findViewById(R.id.queue_np_state);
        summary = findViewById(R.id.queue_summary);
        empty = findViewById(R.id.queue_empty);
        reorderHint = findViewById(R.id.queue_reorder_hint);
        list = findViewById(R.id.queue_list);
        actPlay = findViewById(R.id.q_act_play);
        actReorder = findViewById(R.id.q_act_reorder);
        actUp = findViewById(R.id.q_act_up);
        actDown = findViewById(R.id.q_act_down);
        actRemove = findViewById(R.id.q_act_remove);
        actClear = findViewById(R.id.q_act_clear);
        closeBtn = findViewById(R.id.queue_close);

        adapter = new QueueAdapter(rowListener);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);

        closeBtn.setOnClickListener(v -> close());
        actPlay.setOnClickListener(v -> {
            if (selectedEntryId != null) {
                rowListener.onRowPlay(selectedEntryId);
            }
        });
        actReorder.setOnClickListener(v -> startReorder());
        actUp.setOnClickListener(v -> moveSelected(-1));
        actDown.setOnClickListener(v -> moveSelected(+1));
        actRemove.setOnClickListener(v -> removeSelected());
        actClear.setOnClickListener(v -> confirmClear());

        // RIGHT from the rail → back to the focused row (LEFT from a row
        // to the rail is handled inside QueueAdapter's row key listener).
        for (View rail : new View[]{actPlay, actReorder, actUp, actDown,
                actRemove, actClear}) {
            rail.setOnKeyListener((v, keyCode, event) -> {
                if (event.getAction() != android.view.KeyEvent.ACTION_DOWN) {
                    return false;
                }
                if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
                    focusSelectedRow();
                    return true;
                }
                return false;
            });
        }

        PlaybackState st = manager.getState();
        render(st);
        // Deterministic entry focus: first upcoming row, else close.
        if (adapter.getItemCount() > 0) {
            focusSelectedRowOrFirst();
        } else {
            closeBtn.requestFocus();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        manager.addListener(stateListener);
        tick.post(ticker);
    }

    @Override
    protected void onStop() {
        manager.removeListener(stateListener);
        tick.removeCallbacks(ticker);
        super.onStop();
    }

    @Override
    public void onBackPressed() {
        if (reorderMode) {
            cancelReorder();
            return;
        }
        if (!closedLogged) {
            closedLogged = true;
            android.util.Log.d(TAG, "QueueActivity closed");
        }
        super.onBackPressed();
    }

    private void close() {
        if (reorderMode) {
            cancelReorder();
            return;
        }
        if (!closedLogged) {
            closedLogged = true;
            android.util.Log.d(TAG, "QueueActivity closed");
        }
        finish();
    }

    // --- actions --------------------------------------------------------

    private void moveSelected(int delta) {
        if (selectedEntryId == null) {
            return;
        }
        if (manager.moveQueueEntry(selectedEntryId, delta)) {
            android.util.Log.d(TAG, "moved entry=" + selectedEntryId
                    + " delta=" + delta + " pos="
                    + manager.getQueueEntryIds().indexOf(selectedEntryId));
            focusEntry(selectedEntryId);
        }
    }

    private void removeSelected() {
        if (selectedEntryId == null) {
            return;
        }
        String gone = selectedEntryId;
        int pos = adapter.positionOf(gone);
        int countBefore = adapter.getItemCount();
        // Pre-compute the neighbour that will take the focus, and store it
        // BEFORE removeFromQueue(): the publish inside it rebuilds the list
        // synchronously, and that rebuild refocuses selectedEntryId — it
        // must already point at a row that still exists, otherwise focus
        // is dropped for good.
        String next = null;
        if (pos >= 0 && pos < countBefore - 1) {
            next = adapter.entryIdAt(pos + 1); // slides into slot `pos`
        } else if (countBefore > 1 && pos > 0) {
            next = adapter.entryIdAt(pos - 1); // last row: previous slides up
        }
        selectedEntryId = next;
        if (!manager.removeFromQueue(gone)) {
            selectedEntryId = gone; // nothing changed — restore selection
            return;
        }
        // removeFromQueue published a new revision → render() already
        // rebuilt the list synchronously; just restore focus.
        android.util.Log.d(TAG, "removed entry=" + gone
                + " rows=" + adapter.getItemCount());
        if (next != null) {
            focusEntry(next);
        } else {
            selectedEntryId = null;
            updateActions();
            closeBtn.requestFocus();
        }
    }

    private void confirmClear() {
        if (clearDialogShowing) {
            return;
        }
        int upcoming = Math.max(0, manager.getQueue().size()
                - manager.getState().queueIndex - 1);
        if (upcoming == 0) {
            return;
        }
        clearDialogShowing = true;
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(R.string.clear_dialog_title)
                .setMessage(getString(R.string.clear_dialog_msg, upcoming))
                .setPositiveButton(R.string.clear_dialog_ok, (d, w) -> {
                    clearDialogShowing = false;
                    int n = manager.clearUpcoming();
                    android.util.Log.d(TAG, "cleared rows=" + n);
                    selectedEntryId = null;
                    reorderMode = false;
                    reorderOriginalPos = -1;
                    reorderHint.setVisibility(View.GONE);
                    rebuild(manager.getState(), true);
                    if (adapter.getItemCount() == 0) {
                        closeBtn.requestFocus();
                    }
                })
                .setNegativeButton(R.string.action_cancel,
                        (d, w) -> clearDialogShowing = false)
                .setOnDismissListener(d -> clearDialogShowing = false)
                .show();
        // Deterministic D-pad target: the confirm button.
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).requestFocus();
    }

    private void startReorder() {
        if (selectedEntryId == null || reorderMode) {
            return;
        }
        int pos = adapter.positionOf(selectedEntryId);
        if (pos < 0) {
            return;
        }
        reorderMode = true;
        reorderOriginalPos = pos;
        reorderHint.setVisibility(View.VISIBLE);
        android.util.Log.d(TAG, "reorder on entry=" + selectedEntryId
                + " pos=" + pos);
        rebuild(manager.getState(), true);
        focusEntry(selectedEntryId);
    }

    private void cancelReorder() {
        if (!reorderMode) {
            return;
        }
        String entryId = selectedEntryId;
        int original = reorderOriginalPos;
        reorderMode = false;
        reorderOriginalPos = -1;
        reorderHint.setVisibility(View.GONE);
        if (entryId != null && original >= 0) {
            // Put the entry back exactly where it started.
            manager.moveQueueEntryTo(entryId, original);
            android.util.Log.d(TAG, "reorder cancelled entry=" + entryId
                    + " restored=" + original);
        }
        rebuild(manager.getState(), true);
        if (entryId != null) {
            focusEntry(entryId);
        }
    }

    // --- focus helpers --------------------------------------------------

    private void focusRail() {
        if (actPlay.isEnabled()) {
            actPlay.requestFocus();
        } else if (actClear.isEnabled()) {
            actClear.requestFocus();
        } else {
            closeBtn.requestFocus();
        }
    }

    private void focusSelectedRow() {
        if (selectedEntryId != null) {
            focusEntry(selectedEntryId);
        } else {
            focusSelectedRowOrFirst();
        }
    }

    private void focusSelectedRowOrFirst() {
        if (selectedEntryId != null) {
            focusEntry(selectedEntryId);
            return;
        }
        if (adapter.getItemCount() > 0) {
            String first = adapter.entryIdAt(0);
            if (first != null) {
                focusEntry(first);
            }
        }
    }

    private void focusEntry(String entryId) {
        if (entryId == null) {
            return;
        }
        adapter.requestFocusOn(list, entryId);
    }

    // --- state rendering ------------------------------------------------

    private void updateActions() {
        boolean hasSel = selectedEntryId != null
                && adapter.positionOf(selectedEntryId) >= 0;
        actPlay.setEnabled(hasSel);
        actReorder.setEnabled(hasSel && !reorderMode);
        actUp.setEnabled(hasSel);
        actDown.setEnabled(hasSel);
        actRemove.setEnabled(hasSel);
        int upcoming = adapter.getItemCount();
        actClear.setEnabled(upcoming > 0);
        for (View v : new View[]{actPlay, actReorder, actUp, actDown,
                actRemove, actClear}) {
            v.setAlpha(v.isEnabled() ? 1f : 0.45f);
        }
    }

    private int lastQueueIndex = -1;
    private String lastNpTitle;
    private String lastNpArtist;
    private String lastNpArt;
    private String lastNpState;
    private String lastSummary;

    private void render(PlaybackState s) {
        if (s == null) {
            return;
        }
        String title = s.title.isEmpty()
                ? getString(R.string.playback_idle) : s.title;
        if (!title.equals(lastNpTitle)) {
            lastNpTitle = title;
            npTitle.setText(title);
        }
        String artist = s.artist == null ? "" : s.artist;
        if (!artist.equals(lastNpArtist)) {
            lastNpArtist = artist;
            npArtist.setText(artist);
        }
        String art = s.artworkUrl == null ? "" : s.artworkUrl;
        if (!art.equals(lastNpArt)) {
            lastNpArt = art;
            if (!art.isEmpty()) {
                CoverLoader.load(art, npArt);
            } else {
                npArt.setImageResource(R.mipmap.ic_launcher);
            }
        }
        String stateLabel = stateLabel(s.status);
        if (!stateLabel.equals(lastNpState)) {
            lastNpState = stateLabel;
            npState.setText(stateLabel);
        }
        String sum = getString(R.string.np_queue_count,
                Math.max(0, s.queueIndex + 1), s.queueSize);
        if (!sum.equals(lastSummary)) {
            lastSummary = sum;
            summary.setText(sum);
        }
        if (s.queueRevision != lastRevision
                || s.queueIndex != lastQueueIndex) {
            rebuild(s, false);
        }
    }

    private String stateLabel(PlaybackState.Status status) {
        switch (status) {
            case PLAYING: return getString(R.string.np_state_playing);
            case BUFFERING: return getString(R.string.np_state_buffering);
            case PAUSED: return getString(R.string.np_state_paused);
            case ENDED: return getString(R.string.np_state_ended);
            case ERROR: return getString(R.string.np_state_error);
            default: return getString(R.string.np_state_paused);
        }
    }

    /**
     * Rebuild the Next Up list from the authoritative queue. Called only on
     * revision changes (or explicit refreshes) so the accessibility tree
     * stays idle-friendly while playback ticks.
     */
    private void rebuild(PlaybackState s, boolean forceFocus) {
        lastRevision = s.queueRevision;
        lastQueueIndex = s.queueIndex;
        List<QueueEntry> all = manager.getQueueEntries();
        int cur = Math.max(0, s.queueIndex);
        List<QueueEntry> upcoming = new ArrayList<>();
        for (int i = cur + 1; i < all.size(); i++) {
            upcoming.add(all.get(i));
        }
        boolean hadListFocus = list.hasFocus();
        adapter.submit(upcoming, cur + 1, reorderMode,
                reorderMode ? selectedEntryId : null);
        empty.setVisibility(upcoming.isEmpty() ? View.VISIBLE : View.GONE);
        if (upcoming.isEmpty()) {
            empty.setText(R.string.queue_empty_next);
        }
        // Drop a selection that no longer exists (removed/cleared/natural
        // track transition) — focus stays predictable, never dangling.
        if (selectedEntryId != null
                && adapter.positionOf(selectedEntryId) < 0) {
            selectedEntryId = adapter.getItemCount() > 0
                    ? adapter.entryIdAt(0) : null;
            if (reorderMode) {
                // The moved-into-current or removed entry ends the mode.
                reorderMode = false;
                reorderOriginalPos = -1;
                reorderHint.setVisibility(View.GONE);
            }
        }
        updateActions();
        android.util.Log.d(TAG, "QueueActivity rows=" + upcoming.size()
                + " size=" + all.size());
        if (forceFocus && selectedEntryId != null) {
            focusEntry(selectedEntryId);
        } else if (forceFocus && adapter.getItemCount() == 0) {
            closeBtn.requestFocus();
        } else if (hadListFocus && selectedEntryId != null) {
            // A rebuild recycled the focused row (track advance/jump) —
            // put focus back on the tracked entry so it never gets lost.
            focusEntry(selectedEntryId);
        } else if (hadListFocus && selectedEntryId == null
                && adapter.getItemCount() > 0) {
            focusEntry(adapter.entryIdAt(0));
        }
    }

}
