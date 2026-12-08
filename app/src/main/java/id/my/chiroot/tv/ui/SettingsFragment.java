package id.my.chiroot.tv.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import org.json.JSONObject;

import id.my.chiroot.tv.R;
import id.my.chiroot.tv.auth.AuthManager;
import id.my.chiroot.tv.auth.Session;
import id.my.chiroot.tv.data.ChirootApi;

/**
 * Settings — reference-board rows with real account data (profiles row via
 * Supabase), honest states for features that land in later milestones.
 */
public class SettingsFragment extends Fragment {

    private TextView accountSub;
    private View accountActions;
    private TextView signIn;
    private TextView switchBtn;
    private TextView logoutBtn;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        accountSub = view.findViewById(R.id.settings_account_sub);
        accountActions = view.findViewById(R.id.settings_account_actions);
        signIn = view.findViewById(R.id.settings_sign_in);
        switchBtn = view.findViewById(R.id.settings_switch);
        logoutBtn = view.findViewById(R.id.settings_logout);

        signIn.setOnClickListener(v -> {
            MainActivity host = host();
            if (host != null) {
                host.goLogin();
            }
        });
        switchBtn.setOnClickListener(v -> {
            // Website "Ganti Akun": sign out, then login screen.
            MainActivity host = host();
            if (host != null) {
                host.logoutToLogin();
            }
        });
        logoutBtn.setOnClickListener(v -> {
            MainActivity host = host();
            if (host != null) {
                host.logoutToLogin();
            }
        });

        view.findViewById(R.id.settings_row_devices).setOnClickListener(v ->
                Toast.makeText(requireContext(), R.string.settings_sync_pending,
                        Toast.LENGTH_LONG).show());
        view.findViewById(R.id.settings_row_appearance).setOnClickListener(v ->
                Toast.makeText(requireContext(), R.string.settings_appearance_value,
                        Toast.LENGTH_SHORT).show());
        view.findViewById(R.id.settings_row_playback).setOnClickListener(v ->
                NowPlayingActivity.open(requireContext()));

        TextView aboutDetail = view.findViewById(R.id.settings_about_detail);
        view.findViewById(R.id.settings_row_about).setOnClickListener(v -> {
            if (aboutDetail.getVisibility() == View.VISIBLE) {
                aboutDetail.setVisibility(View.GONE);
                return;
            }
            try {
                String version = requireContext().getPackageManager()
                        .getPackageInfo(requireContext().getPackageName(), 0).versionName;
                aboutDetail.setText(getString(R.string.settings_version,
                        version == null ? "?" : version, buildNumber()));
            } catch (Exception e) {
                aboutDetail.setText(R.string.settings_about_body);
            }
            aboutDetail.setVisibility(View.VISIBLE);
        });

        bindAccount();
    }

    private int buildNumber() {
        try {
            return requireContext().getPackageManager()
                    .getPackageInfo(requireContext().getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    private MainActivity host() {
        return getActivity() instanceof MainActivity ? (MainActivity) getActivity() : null;
    }

    private void bindAccount() {
        AuthManager.get(requireContext()).ensureFreshToken((fresh, error) -> {
            if (!isAdded()) {
                return;
            }
            if (fresh == null) {
                accountSub.setText(R.string.settings_account_guest_sub);
                signIn.setVisibility(View.VISIBLE);
                accountActions.setVisibility(View.GONE);
                return;
            }
            bindAccountWithSession(fresh);
        });
    }

    private void bindAccountWithSession(final Session session) {
        signIn.setVisibility(View.GONE);
        accountActions.setVisibility(View.VISIBLE);
        accountSub.setText(session.email.isEmpty() ? session.userId : session.email);

        // Enrich with the profiles row (display_name) — same table the site reads.
        ChirootApi.fetchProfile(session.userId, session.accessToken,
                (JSONObject row, String message) -> {
                    if (!isAdded() || row == null) {
                        return;
                    }
                    String displayName = row.optString("display_name", "").trim();
                    if (!displayName.isEmpty()) {
                        accountSub.setText(displayName + " · " + session.email);
                    }
                });
    }

    @Override
    public void onResume() {
        super.onResume();
        bindAccount();
    }
}
