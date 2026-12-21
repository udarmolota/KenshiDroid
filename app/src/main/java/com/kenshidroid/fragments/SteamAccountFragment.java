package com.kenshidroid.fragments;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;
import androidx.fragment.app.Fragment;

import com.kenshidroid.R;
import com.kenshidroid.steam.SteamLogin;
import com.kenshidroid.steam.SteamPlaytime;

/**
 * Steam account (ported from RimDroid and Zomdroid), two switches:
 * - "Remember my Steam sign-in": on signs in (approved in Steam Mobile) and keeps an encrypted token,
 *   never the password; off forgets it. The game start's own sign-in can remember it too.
 * - "Count play time on Steam": the game start signs in first and Steam counts Kenshi's hours
 *   ({@link SteamPlaytime}).
 * Kenshi has no Steam Cloud saves and no achievements, so there is nothing else to sync.
 */
public class SteamAccountFragment extends Fragment {
    private Context appCtx;
    private TextView tvAccount;
    private SwitchCompat swRemember, swPlaytime;
    private final CompoundButton.OnCheckedChangeListener rememberChanged = (b, on) -> {
        if (on) signIn();
        else confirmForget();
    };

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle state) {
        return inflater.inflate(R.layout.fragment_steam_account, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle state) {
        super.onViewCreated(v, state);
        appCtx = requireContext().getApplicationContext();
        tvAccount = v.findViewById(R.id.tv_steam_account);
        swRemember = v.findViewById(R.id.sw_steam_remember);
        swPlaytime = v.findViewById(R.id.sw_steam_playtime);
        swPlaytime.setChecked(SteamPlaytime.isEnabled(appCtx));
        swPlaytime.setOnCheckedChangeListener((b, on) -> SteamPlaytime.setEnabled(appCtx, on));
    }

    @Override
    public void onResume() {
        super.onResume();
        refresh();
    }

    /** Shows the remembered sign-in; the switch follows it, without running its own listener. */
    private void refresh() {
        if (!isAdded()) return;
        SteamLogin saved = SteamLogin.saved(appCtx);
        swRemember.setOnCheckedChangeListener(null);
        swRemember.setChecked(saved != null);
        swRemember.setOnCheckedChangeListener(rememberChanged);
        tvAccount.setText(saved != null ? getString(R.string.steam_account_signed_in_as, saved.accountName())
                : getString(R.string.steam_account_signed_out));
    }

    private void signIn() {
        SteamPlaytimeLaunch.remember(this, login -> refresh());
    }

    private void confirmForget() {
        SteamLogin saved = SteamLogin.saved(appCtx);
        if (saved == null) { refresh(); return; }
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireActivity(),
                R.style.ThemeOverlay_RimDroid_ButtonDialog)
                .setTitle(saved.accountName())
                .setMessage(R.string.steam_account_forget_confirm)
                .setPositiveButton(R.string.steam_session_forget, (d, w) -> {
                    if (!SteamLogin.forget(appCtx))
                        Toast.makeText(appCtx, R.string.steam_session_forget_failed, Toast.LENGTH_LONG).show();
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, (d, w) -> refresh())
                .setOnCancelListener(d -> refresh())
                .show();
    }
}
