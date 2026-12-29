package com.kenshidroid.fragments;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.RadioButton;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import androidx.fragment.app.Fragment;

import com.kenshidroid.InstanceSettings;
import com.kenshidroid.LauncherPreferences;
import com.kenshidroid.LauncherPreferences.VulkanDriverOption;
import com.kenshidroid.R;
import com.kenshidroid.game.GameInstance;
import com.kenshidroid.game.GameInstanceManager;

import java.util.List;

public class SettingsFragment extends Fragment {

    /** Kenshi: the driver file picker (bindKenshiDriver); the instance it imports for. */
    private GameInstance driverTarget;
    private final androidx.activity.result.ActivityResultLauncher<String[]> pickDriver =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                    this::importDriver);

    /** Pass the instance name via arguments so this page edits THAT instance's settings. */
    public static final String ARG_INSTANCE = "instance";
    /** Kenshi: open the list of Vulkan drivers at once (the launcher's old Vulkan warning). */
    public static final String ARG_PICK_DRIVER = "pick_driver";

    private LauncherPreferences prefs;
    private InstanceSettings inst;   // per-instance: renderer / driver / debug / interpreter / scale / controls
    private String instanceName;     // the instance this page edits

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings, container, false);
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        prefs = LauncherPreferences.requireSingleton();

        // Which instance are we editing? Argument (from the launcher card's gear) → last launched →
        // first installed → a "default" profile (degenerate case when no instances exist yet).
        String instName = getArguments() != null ? getArguments().getString(ARG_INSTANCE) : null;
        if (instName == null || instName.isEmpty()) instName = prefs.getLastInstanceName();
        if (instName == null || instName.isEmpty()) {
            List<GameInstance> all = GameInstanceManager.requireSingleton().getInstances();
            if (!all.isEmpty()) instName = all.get(0).getName();
        }
        if (instName == null || instName.isEmpty()) instName = "default";
        instanceName = instName;
        inst = new InstanceSettings(instName);
        // "Settings" stays the title; the instance's name goes under it, smaller (the toolbar's subtitle).
        requireActivity().setTitle(R.string.nav_settings);
        setToolbarSubtitle(instName);

        Switch swDebug        = view.findViewById(R.id.sw_debug);
        Switch swDragPan      = view.findViewById(R.id.sw_drag_pan);
        Switch swReverse      = view.findViewById(R.id.sw_reverse_landscape);
        Switch swCompat       = view.findViewById(R.id.sw_compat_mode);
        Switch swHaptic       = view.findViewById(R.id.sw_haptic);
        final android.widget.Button btnSteamDl = view.findViewById(R.id.btn_steam_dl);
        final TextView tvSteamDlStatus = view.findViewById(R.id.tv_steam_dl_status);

        // Renderer chooser: ZINK_ZFA (GPU via Vulkan, default) or MOBILEGLUES (GPU via the phone's
        // own GLES driver — zero Vulkan; first full 1.5 session 2026-08-09, 62 fps on the S25).
        // MobileGlues replaced the short-lived softpipe (CPU, 1-2 fps) entry the same day; the
        // softpipe path itself was removed later as it never became usable.
        // GL4ES / ZINK_OSMESA stay hidden; any instance set to a non-UI renderer migrates to ZFA.
        android.widget.RadioGroup rgRenderer = view.findViewById(R.id.rg_renderer);
        android.widget.RadioButton rbZinkZfa = view.findViewById(R.id.rb_zink_zfa);
        android.widget.RadioButton rbMobileGlues = view.findViewById(R.id.rb_mobileglues);
        switch (inst.getRenderer()) {
            case MOBILEGLUES:
                rbMobileGlues.setChecked(true);
                break;
            case ZINK_ZFA:
            default:
                rbZinkZfa.setChecked(true);
                inst.setRenderer(LauncherPreferences.Renderer.ZINK_ZFA);
                break;
        }
        rgRenderer.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == R.id.rb_zink_zfa) {
                inst.setRenderer(LauncherPreferences.Renderer.ZINK_ZFA);
            } else if (checkedId == R.id.rb_mobileglues) {
                inst.setRenderer(LauncherPreferences.Renderer.MOBILEGLUES);
            }
        });
        swDebug.setChecked(inst.isDebug());
        swDragPan.setChecked(inst.isDragPan());
        swDragPan.setOnCheckedChangeListener((btn, checked) -> inst.setDragPan(checked));
        // Mirrored landscape: opt-in for USB-C gamepad cradles that hold the phone the other way up.
        // Takes effect on the next launch (orientation is requested once in GameActivity.onCreate).
        swReverse.setChecked(inst.isReverseLandscape());
        swReverse.setOnCheckedChangeListener((btn, checked) -> inst.setReverseLandscape(checked));
        // Compatibility mode: box64 FP/barrier tuning (WEAKBARRIER=2 + X87DOUBLE=1) that lets the game launch
        // on devices hit by the deep "won't start / black screen" bug (Adreno 610/725, weak-Vulkan Mali).
        swCompat.setChecked(inst.isCompatibilityMode());
        // No warning dialog on enabling it any more: it sent players to the RimDroidSaveFix mod, and
        // the save bug that mod worked around is fixed at the root (box64 qsort). The switch's own
        // hint already says it is slower and only helps some devices.
        swCompat.setOnCheckedChangeListener((btn, checked) -> inst.setCompatibilityMode(checked));
        GameInstance engineInstance = null;
        for (GameInstance candidate : GameInstanceManager.requireSingleton().getInstances()) {
            if (candidate.getName().equals(instanceName)) engineInstance = candidate;
        }
        swHaptic.setChecked(inst.isHapticFeedback());
        swHaptic.setOnCheckedChangeListener((btn, checked) -> inst.setHapticFeedback(checked));
        // In-game overlay — GLOBAL: off / classic FPS counter / full performance bar (ported from
        // ValDroid). Shows the true presented frame rate; the bar adds what it is up against.
        // Takes effect next game launch.
        android.widget.RadioGroup rgHud = view.findViewById(R.id.rg_hud);
        switch (prefs.getHudMode()) {
            case LauncherPreferences.HUD_FULL: rgHud.check(R.id.rb_hud_full); break;
            case LauncherPreferences.HUD_FPS:  rgHud.check(R.id.rb_hud_fps);  break;
            default:                           rgHud.check(R.id.rb_hud_off);  break;
        }
        rgHud.setOnCheckedChangeListener((group, checkedId) -> prefs.setHudMode(
                checkedId == R.id.rb_hud_full ? LauncherPreferences.HUD_FULL
              : checkedId == R.id.rb_hud_fps  ? LauncherPreferences.HUD_FPS
              : LauncherPreferences.HUD_OFF));
        // Audio has no UI: it's always on. Raw Vorbis decodes clean since the box64 qsort_r fix, so the
        // launcher loads the libasound→AAudio shim on every launch (GameLauncher) — no toggle, no pack.

        // Advanced: per-instance extra env vars (KEY=VALUE, space-separated). ClrActivity applies them after its
        // own, before .NET starts. Diagnostic/perf knob (e.g. DOTNET_GCConserveMemory=5).
        final android.widget.EditText etEnv = view.findViewById(R.id.et_env_vars);
        String envCur = inst.getEnvVars();
        etEnv.setText(envCur != null ? envCur : "");
        etEnv.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                inst.setEnvVars(s.toString().replace('\n', ' '));   // newlines → spaces (KEY=VALUE list)
            }
        });
        // The whole Advanced card is collapsed by default (power-user diagnostics — too many testers
        // wandered in). Tap the header to expand/collapse; the arrow flips to match.
        final TextView advHeader = view.findViewById(R.id.tv_advanced_header);
        final View advContent = view.findViewById(R.id.ll_advanced_content);
        advHeader.setOnClickListener(v -> {
            boolean show = advContent.getVisibility() != View.VISIBLE;
            advContent.setVisibility(show ? View.VISIBLE : View.GONE);
            advHeader.setCompoundDrawablesWithIntrinsicBounds(0, 0,
                    show ? android.R.drawable.arrow_up_float : android.R.drawable.arrow_down_float, 0);
        });

        // (The old Steam auth-only spike + on-device sound-pack generator shared this button; both are
        //  gone now — Steam auth moved to the Download screen, and audio is always-on raw Vorbis.)

        // Anon-mod-download spike — REMOVED (the real anonymous downloader shipped). Button hidden.
        // The old Steam downloader spike button (full game download, 1.5 only) stays hidden: the
        // "Download game (Steam)" screen replaced it.
        btnSteamDl.setVisibility(View.GONE);
        tvSteamDlStatus.setVisibility(View.GONE);

        // (Steam Cloud saves moved out of debug into its own screen: drawer -> "Steam Cloud saves"
        //  = CloudSavesFragment. The old debug spike button here was removed.)

        // "Upload your custom driver" link (under the driver picker) → the device-global import screen.
        View tvUpload = view.findViewById(R.id.tv_upload_driver);
        tvUpload.setOnClickListener(v ->
                androidx.navigation.Navigation.findNavController(v).navigate(R.id.action_open_custom_driver));

        swDebug.setOnCheckedChangeListener((btn, checked) -> {
            inst.setDebug(checked);   // per-instance debug
            // The Steam spike buttons
            // (btnSteamDl/btnSteamSpike — superseded by the Download screen) all stay fully hidden.
        });


        // --- Vulkan driver picker ---
        Spinner spDriver = view.findViewById(R.id.spinner_vulkan_driver);
        // The "Custom driver (imported)" entry is only usable once a driver has been imported
        // (App settings → Import custom Vulkan driver). Until then it is shown greyed-out and
        // cannot be selected.
        final boolean customAvailable = com.kenshidroid.CustomDriverInstaller.isInstalled();
        ArrayAdapter<VulkanDriverOption> driverAdapter = new ArrayAdapter<VulkanDriverOption>(
                requireContext(), android.R.layout.simple_spinner_item,
                LauncherPreferences.VULKAN_DRIVERS) {
            private boolean isCustom(int pos) {
                return com.kenshidroid.C.deps.CUSTOM_DRIVER_FILENAME.equals(
                        LauncherPreferences.VULKAN_DRIVERS.get(pos).soName);
            }
            @Override public boolean areAllItemsEnabled() { return customAvailable; }
            @Override public boolean isEnabled(int pos) { return customAvailable || !isCustom(pos); }
            @Override public View getDropDownView(int pos, View convertView, android.view.ViewGroup parent) {
                View v = super.getDropDownView(pos, convertView, parent);
                boolean enabled = isEnabled(pos);
                if (v instanceof TextView) ((TextView) v).setEnabled(enabled);
                v.setEnabled(enabled);
                v.setAlpha(enabled ? 1f : 0.4f);
                return v;
            }
        };
        driverAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spDriver.setAdapter(driverAdapter);

        // If the saved choice was the custom driver but none is imported, fall back to System.
        int driverIdx = inst.getVulkanDriverIndex();
        if (!customAvailable && com.kenshidroid.C.deps.CUSTOM_DRIVER_FILENAME.equals(
                LauncherPreferences.VULKAN_DRIVERS.get(driverIdx).soName)) {
            driverIdx = 0;
            inst.setVulkanDriverSo(LauncherPreferences.VULKAN_DRIVERS.get(0).soName);
        }
        spDriver.setSelection(driverIdx);
        spDriver.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View v, int pos, long id) {
                if (!customAvailable && com.kenshidroid.C.deps.CUSTOM_DRIVER_FILENAME.equals(
                        LauncherPreferences.VULKAN_DRIVERS.get(pos).soName)) {
                    spDriver.setSelection(0);   // disabled entry — revert to System
                    return;
                }
                inst.setVulkanDriverSo(LauncherPreferences.VULKAN_DRIVERS.get(pos).soName);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        // --- Recommended driver: detect the GPU and pick the matching bundled driver ---
        View btnRecommend = view.findViewById(R.id.btn_recommend_driver);
        btnRecommend.setOnClickListener(v -> {
            btnRecommend.setEnabled(false);
            new Thread(() -> {
                com.kenshidroid.GpuInfo gpu = com.kenshidroid.GpuInfo.query();
                String so = gpu.recommendedDriverSo();
                int idx = 0;
                for (int i = 0; i < LauncherPreferences.VULKAN_DRIVERS.size(); i++) {
                    if (LauncherPreferences.VULKAN_DRIVERS.get(i).soName.equals(so)) { idx = i; break; }
                }
                final int fIdx = idx;
                final String label = LauncherPreferences.VULKAN_DRIVERS.get(idx).label;
                if (!isAdded()) return;
                requireActivity().runOnUiThread(() -> {
                    spDriver.setSelection(fIdx);   // fires onItemSelected → persists the choice
                    btnRecommend.setEnabled(true);
                    android.widget.Toast.makeText(requireContext(),
                            getString(R.string.driver_recommend_result, gpu.displayName(), label),
                            android.widget.Toast.LENGTH_LONG).show();
                });
            }, "rd-gpu-detect").start();
        });

        // --- Gamepad button mapping (fix swapped/inverted controllers) ---
        view.findViewById(R.id.btn_gamepad_mapper).setOnClickListener(v ->
            startActivity(new android.content.Intent(requireContext(), com.kenshidroid.GamepadMapperActivity.class)));
        Switch swSwapSticks = view.findViewById(R.id.sw_swap_sticks);
        swSwapSticks.setChecked(com.kenshidroid.input.GamepadMapping.swapSticks(requireContext()));
        swSwapSticks.setOnCheckedChangeListener((b, checked) ->
                com.kenshidroid.input.GamepadMapping.setSwapSticks(requireContext(), checked));

        // --- Render resolution (Video card): vertical radios, just the resolution text. Per-device
        // presets from a ~720p floor up to native. Lower = more FPS on weak GPUs + a bigger (blurrier)
        // UI; native is sharpest. The floor keeps render >= ~1280x768 (RimWorld UI minimum), per-device.
        // Applied at the next launch.
        android.widget.RadioGroup rgRes = view.findViewById(R.id.rg_render_res);
        android.graphics.Rect bounds =
                requireActivity().getWindowManager().getCurrentWindowMetrics().getBounds();
        final int sLong  = Math.max(bounds.width(), bounds.height());   // landscape width
        final int sShort = Math.min(bounds.width(), bounds.height());   // landscape height = native render height
        final int MIN = LauncherPreferences.minRenderScalePercent(sLong, sShort);
        final int MID = Math.max(MIN + 1, Math.min(99, (MIN + 100) / 2));
        java.util.LinkedHashSet<Integer> pctSet = new java.util.LinkedHashSet<>();
        pctSet.add(MIN); pctSet.add(MID); pctSet.add(100);
        final java.util.List<Integer> pcts = new java.util.ArrayList<>(pctSet);
        java.util.Collections.sort(pcts);   // ascending; displayed native (high) → floor (low)

        final int curPct = Math.max(MIN, inst.getRenderScalePercent());
        final boolean curFixed = inst.getFixedResMode() != com.kenshidroid.InstanceSettings.FIXED_NONE;
        int nearestPct = pcts.get(0), nearestD = Integer.MAX_VALUE;   // relative preset closest to the stored %
        for (int p : pcts) { int d = Math.abs(p - curPct); if (d < nearestD) { nearestD = d; nearestPct = p; } }

        final int FIXED_TAG = -1;   // sentinel tag = the fixed 1366x768 letterboxed radio (not a percent)
        for (int i = pcts.size() - 1; i >= 0; i--) {   // native first, down to the floor
            int p = pcts.get(i);
            int W = Math.round(sLong * p / 100f), H = Math.round(sShort * p / 100f);
            android.widget.RadioButton rb = new android.widget.RadioButton(requireContext());
            rb.setId(View.generateViewId());
            rb.setText(W + "×" + H + " (" + getString(R.string.render_res_fullscreen) + ")");
            rb.setTag(p);
            rgRes.addView(rb);
            if (!curFixed && p == nearestPct) rb.setChecked(true);
        }
        android.widget.RadioButton rbFixed = new android.widget.RadioButton(requireContext());
        rbFixed.setId(View.generateViewId());
        rbFixed.setText("1366×768 (" + getString(R.string.render_res_black_margins) + ")");
        rbFixed.setTag(FIXED_TAG);
        rgRes.addView(rbFixed);
        if (curFixed) rbFixed.setChecked(true);

        rgRes.setOnCheckedChangeListener((group, checkedId) -> {   // set after the initial checks → no spurious writes
            View rb = group.findViewById(checkedId);
            if (rb == null || rb.getTag() == null) return;
            int tag = (Integer) rb.getTag();
            if (tag == FIXED_TAG) {
                inst.setFixedResMode(com.kenshidroid.InstanceSettings.FIXED_720_16_9);
            } else {
                inst.setFixedResMode(com.kenshidroid.InstanceSettings.FIXED_NONE);
                inst.setRenderScalePercent(tag);   // while fixed mode is off, GameActivity uses this %
            }
        });

        // Texture compression tier: No / Low / Ultra low (see InstanceSettings.getTexTier).
        // Takes effect on the next launch.
        android.widget.RadioGroup rgTexq = view.findViewById(R.id.rg_texq);
        switch (inst.getTexTier()) {
            case com.kenshidroid.InstanceSettings.TEX_ULTRA: rgTexq.check(R.id.rb_texq_ultra); break;
            case com.kenshidroid.InstanceSettings.TEX_LOW:   rgTexq.check(R.id.rb_texq_low);   break;
            default:                                     rgTexq.check(R.id.rb_texq_no);    break;
        }
        rgTexq.setOnCheckedChangeListener((group, checkedId) -> {
            int tier = (checkedId == R.id.rb_texq_ultra) ? com.kenshidroid.InstanceSettings.TEX_ULTRA
                     : (checkedId == R.id.rb_texq_low)   ? com.kenshidroid.InstanceSettings.TEX_LOW
                     : com.kenshidroid.InstanceSettings.TEX_NONE;
            inst.setTexTier(tier);
        });

        bindLanguage(view, engineInstance);

        // FPS cap: three radio buttons — 30 / 60 / No limit (0 = off). Takes effect on next launch.
        android.widget.RadioGroup rgFps = view.findViewById(R.id.rg_fps_cap);
        final GameInstance shown = engineInstance;
        boolean kenshi = shown != null && com.kenshidroid.game.KenshiEngine.isKenshi(shown);
        int curCap = kenshi ? new com.kenshidroid.game.KenshiGraphics(shown).fps() : inst.getFpsCap();
        if (curCap == 30)      rgFps.check(R.id.rb_fps_30);
        else if (curCap == 60) rgFps.check(R.id.rb_fps_60);
        else if (curCap == 0)  rgFps.check(R.id.rb_fps_off);   // else a limit of the player's own, set in the game
        rgFps.setOnCheckedChangeListener((group, checkedId) -> {
            int cap = (checkedId == R.id.rb_fps_30) ? 30
                    : (checkedId == R.id.rb_fps_60) ? 60 : 0;
            if (kenshi) new com.kenshidroid.game.KenshiGraphics(shown).chooseFps(cap);
            else inst.setFpsCap(cap);
        });
    }

    /** The toolbar's second, smaller line; null clears it (on leaving: other screens have none). */
    private void setToolbarSubtitle(String text) {
        if (getActivity() instanceof androidx.appcompat.app.AppCompatActivity) {
            androidx.appcompat.app.ActionBar ab =
                    ((androidx.appcompat.app.AppCompatActivity) getActivity()).getSupportActionBar();
            if (ab != null) ab.setSubtitle(text);
        }
    }

    @Override
    public void onDestroyView() {
        setToolbarSubtitle(null);
        super.onDestroyView();
    }

    /**
     * Game language (Kenshi only): the install's languages (KenshiLanguage), written to its settings.cfg.
     * Takes effect on the next launch.
     */
    /**
     * Kenshi's graphics, four cards in place of RimWorld's texture card (card_texq): the preset, then
     * MeitouClient's five texture levels, the 3D resolution and the Vulkan driver, all three folded. The first three
     * show what the game's own settings hold, and a choice is written into them once (game.KenshiGraphics).
     */
    private void bindKenshiTextures(View view, GameInstance gi) {
        com.kenshidroid.InstanceSettings inst = gi.settings();
        view.findViewById(R.id.card_texq).setVisibility(View.GONE);
        for (int id : new int[] { R.id.card_kenshi_preset, R.id.card_kenshi_tex, R.id.card_kenshi_3d,
                R.id.card_kenshi_driver, R.id.card_kenshi_mobile_hud, R.id.ll_kenshi_performance })
            view.findViewById(id).setVisibility(View.VISIBLE);
        Switch performance = view.findViewById(R.id.sw_kenshi_performance);
        performance.setChecked(inst.getKenshiPerformanceDiagnostics());
        performance.setOnCheckedChangeListener((button, enabled) -> inst.setKenshiPerformanceDiagnostics(enabled));
        Switch mobileHud = view.findViewById(R.id.sw_kenshi_mobile_hud);
        mobileHud.setChecked(inst.getKenshiMobileHud());
        mobileHud.setOnCheckedChangeListener((button, enabled) -> inst.setKenshiMobileHud(enabled));
        bindKenshiMali(view, gi);
        foldable(view.findViewById(R.id.tv_kq_header), view.findViewById(R.id.ll_kq_body), R.string.kq_label);
        foldable(view.findViewById(R.id.tv_k3_header), view.findViewById(R.id.ll_k3_body), R.string.k3_label);
        foldable(view.findViewById(R.id.tv_kd_header), view.findViewById(R.id.ll_kd_body), R.string.kd_label);
        com.kenshidroid.game.KenshiGraphics now = new com.kenshidroid.game.KenshiGraphics(gi);

        bindKenshiDriver(view, gi);
        if (getArguments() != null && getArguments().getBoolean(ARG_PICK_DRIVER)) {
            getArguments().remove(ARG_PICK_DRIVER);   // once, not again when the screen is rebuilt
            android.widget.Button driver = view.findViewById(R.id.btn_kenshi_driver);
            driver.post(() -> {
                if (!isAdded()) return;
                driver.requestRectangleOnScreen(new android.graphics.Rect(0, 0, driver.getWidth(), driver.getHeight()), true);
                driver.performClick();
            });
        }

        // The 3D resolution: as the preset has it, or a percent of the screen of its own.
        android.widget.RadioGroup scales = view.findViewById(R.id.rg_kenshi_3d);
        final int[] scaleIds = { R.id.rb_k3_0, R.id.rb_k3_1, R.id.rb_k3_2, R.id.rb_k3_3 };
        for (int i = 1; i < scaleIds.length; i++)
            ((RadioButton) view.findViewById(scaleIds[i])).setText(
                    com.kenshidroid.InstanceSettings.KENSHI_3D_SCALES[i] + " %");
        for (int i = 0; i < scaleIds.length; i++)
            if (com.kenshidroid.InstanceSettings.KENSHI_3D_SCALES[i] == now.scale()) scales.check(scaleIds[i]);
        scales.setOnCheckedChangeListener((g, checkedId) -> {
            for (int i = 0; i < scaleIds.length; i++)
                if (scaleIds[i] == checkedId)
                    new com.kenshidroid.game.KenshiGraphics(gi).chooseScale(com.kenshidroid.InstanceSettings.KENSHI_3D_SCALES[i]);
            showKenshiGraphics(view, gi);
        });

        // The presets (KenshiEngine.presetArgs) and the texture levels, a button each: the one in force is pressed in. After a change in the
        // game no preset is.
        android.widget.LinearLayout presets = view.findViewById(R.id.ll_kp_choices);
        int suits = com.kenshidroid.game.KenshiAdvice.preset(requireContext());
        for (int i = 0; i < PRESET_NAMES.length; i++) {
            final int level = i;
            String note = getString(i == suits ? R.string.kp_note_advised : PRESET_NOTES[i]);
            addChoice(presets, PRESET_NAMES[i], note, com.kenshidroid.game.KenshiAdvice.describe(requireContext(), i), v -> {
                new com.kenshidroid.game.KenshiGraphics(gi).choosePreset(level);
                scales.check(scaleIds[0]);   // the preset's again
                showKenshiGraphics(view, gi);
            });
        }
        android.widget.LinearLayout textures = view.findViewById(R.id.ll_kq_choices);
        int finest = com.kenshidroid.game.KenshiAdvice.textures(requireContext());
        for (int i = 0; i < TEXTURE_NAMES.length; i++) {
            final int level = i;
            String size = i == 0 ? getString(R.string.kq_note_full) : getString(R.string.kq_note_part, "1/" + (1 << i));
            addChoice(textures, TEXTURE_NAMES[i], i == finest ? getString(R.string.kq_note_advised, size) : size, null, v -> {
                new com.kenshidroid.game.KenshiGraphics(gi).chooseTextures(level);
                showKenshiGraphics(view, gi);
            });
        }
        showKenshiGraphics(view, gi);
    }

    private static final int[] PRESET_NAMES = { R.string.kp_minimal, R.string.kp_medium, R.string.kp_high, R.string.kp_ultra };
    private static final int[] PRESET_NOTES =
            { R.string.kp_note_minimal, R.string.kp_note_medium, R.string.kp_note_high, R.string.kp_note_ultra };
    private static final int[] TEXTURE_NAMES =
            { R.string.kq_max, R.string.kq_high, R.string.kq_medium, R.string.kq_low, R.string.kq_fugly };

    /** Adds a button with a few words beside it; {@code details}, if any, unfold when those are tapped. */
    private void addChoice(android.widget.LinearLayout list, int name, String note, String details, View.OnClickListener choose) {
        View row = getLayoutInflater().inflate(R.layout.item_kenshi_choice, list, false);
        android.widget.Button button = row.findViewById(R.id.btn_choice);
        button.setText(name);
        button.setOnClickListener(choose);
        ((TextView) row.findViewById(R.id.tv_choice_note)).setText(note);
        if (details != null) {
            TextView text = row.findViewById(R.id.tv_choice_details);
            text.setText(details);
            unfoldable(row.findViewById(R.id.ll_choice_header), row.findViewById(R.id.iv_choice_expand), text);
        }
        list.addView(row);
    }

    /**
     * On a Mali phone, the switches of what faults there, off from the start, each with its explanation folded away beside it. The first shows
     * what the game's settings hold, as the presets do. The Christmas event's is shown on its days only.
     */
    private void bindKenshiMali(View view, GameInstance gi) {
        if (!com.kenshidroid.GpuInfo.query().isMali()) return;
        view.findViewById(R.id.card_kenshi_mali).setVisibility(View.VISIBLE);

        Switch groundRain = view.findViewById(R.id.sw_kenshi_ground_rain);
        groundRain.setChecked(new com.kenshidroid.game.KenshiGraphics(gi).groundRain());
        groundRain.setOnCheckedChangeListener((button, enabled) -> new com.kenshidroid.game.KenshiGraphics(gi).chooseGroundRain(enabled));
        android.widget.ImageView groundRainArrow = view.findViewById(R.id.iv_kenshi_ground_rain);
        unfoldable(groundRainArrow, groundRainArrow, view.findViewById(R.id.tv_kenshi_ground_rain));

        if (!com.kenshidroid.InstanceSettings.kenshiChristmasDays()) return;
        view.findViewById(R.id.ll_kenshi_christmas).setVisibility(View.VISIBLE);
        com.kenshidroid.InstanceSettings inst = gi.settings();
        Switch christmas = view.findViewById(R.id.sw_kenshi_christmas);
        christmas.setChecked(inst.getKenshiChristmas());
        christmas.setOnCheckedChangeListener((button, enabled) -> inst.setKenshiChristmas(enabled));
        android.widget.ImageView christmasArrow = view.findViewById(R.id.iv_kenshi_christmas);
        unfoldable(christmasArrow, christmasArrow, view.findViewById(R.id.tv_kenshi_christmas));
    }

    /** Shows {@code arrow}; a tap on {@code header} opens or closes {@code details}. */
    private static void unfoldable(View header, android.widget.ImageView arrow, View details) {
        arrow.setVisibility(View.VISIBLE);
        arrow.setImageResource(R.drawable.mt_icon_expand_more);
        details.setVisibility(View.GONE);
        header.setOnClickListener(v -> {
            boolean open = details.getVisibility() != View.VISIBLE;
            details.setVisibility(open ? View.VISIBLE : View.GONE);
            arrow.setImageResource(open ? R.drawable.mt_icon_expand_less : R.drawable.mt_icon_expand_more);
        });
    }

    /** Presses in the buttons of the preset and texture level in force, and says below them what is in force and whether it suits the phone. */
    private void showKenshiGraphics(View view, GameInstance gi) {
        android.content.Context context = requireContext();
        com.kenshidroid.game.KenshiGraphics now = new com.kenshidroid.game.KenshiGraphics(gi);
        int preset = now.preset(), level = now.textures();
        press(view.findViewById(R.id.ll_kp_choices), preset);
        press(view.findViewById(R.id.ll_kq_choices), level);

        com.kenshidroid.game.KenshiAdvice.Verdict verdict = com.kenshidroid.game.KenshiAdvice.judge(context, now);
        int suits = com.kenshidroid.game.KenshiAdvice.preset(context);
        showStatus(view.findViewById(R.id.kp_status),
                preset < 0 ? getString(R.string.kp_own) : getString(R.string.kp_now, getString(PRESET_NAMES[preset])), verdict.light,
                verdict.excess.isEmpty() ? "" : verdict.excess + "\n" + getString(R.string.kp_advice_how, getString(PRESET_NAMES[suits])));

        // Three different levels set in the game: no button is pressed, and the line names each.
        int[] mixed = level < 0 ? now.mixedTextures() : null;
        int best = com.kenshidroid.game.KenshiAdvice.textures(context);
        int finest = mixed == null ? level : Math.min(mixed[0], Math.min(mixed[1], mixed[2]));
        int light = finest < 0 ? com.kenshidroid.game.KenshiAdvice.UNKNOWN
                : com.kenshidroid.game.KenshiAdvice.judgeTextures(context, now, finest);
        showStatus(view.findViewById(R.id.kq_status), mixed != null
                        ? getString(R.string.kq_mixed, getString(TEXTURE_NAMES[mixed[0]]), getString(TEXTURE_NAMES[mixed[1]]),
                                getString(TEXTURE_NAMES[mixed[2]]))
                        : level < 0 ? getString(R.string.kp_own) : getString(R.string.kp_now, getString(TEXTURE_NAMES[level])),
                light, light > 0 ? getString(R.string.kq_advice_how, getString(TEXTURE_NAMES[best])) : "");
    }

    /** The choice in force is pressed in: its button is disabled and darker (AppTheme.Button.Choice). */
    private static void press(android.widget.LinearLayout choices, int chosen) {
        for (int i = 0; i < choices.getChildCount(); i++)
            choices.getChildAt(i).findViewById(R.id.btn_choice).setEnabled(i != chosen);
    }

    /** {@code light} is one of KenshiAdvice's; UNKNOWN shows none. */
    private static void showStatus(View status, String now, int light, String details) {
        ((TextView) status.findViewById(R.id.tv_status_now)).setText(now);
        View row = status.findViewById(R.id.ll_status_light);
        android.widget.ImageView arrow = status.findViewById(R.id.iv_status_expand);
        TextView text = status.findViewById(R.id.tv_status_details);
        text.setText(details);
        text.setVisibility(View.GONE);
        row.setVisibility(light < 0 ? View.GONE : View.VISIBLE);
        if (light < 0) return;
        final int[] colors = { R.color.advice_green, R.color.advice_yellow, R.color.advice_red };
        final int[] words = { R.string.kp_advice_ok, R.string.kp_advice_a_little, R.string.kp_advice_lower };
        ((android.widget.ImageView) status.findViewById(R.id.iv_status_dot)).setImageTintList(
                androidx.core.content.ContextCompat.getColorStateList(status.getContext(), colors[light]));
        ((TextView) status.findViewById(R.id.tv_status_advice)).setText(words[light]);
        if (details.isEmpty()) {
            arrow.setVisibility(View.GONE);
            row.setOnClickListener(null);
            row.setClickable(false);
        } else {
            unfoldable(row, arrow, text);
        }
    }

    /** A card folded under its header: tapping the header opens or closes {@code body}; the arrow shows which. */
    private void foldable(TextView header, View body, int label) {
        Runnable show = () -> header.setText(getString(label)
                + (body.getVisibility() == View.VISIBLE ? "  \u25BE" : "  \u25B8"));
        show.run();
        header.setOnClickListener(v -> {
            body.setVisibility(body.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            show.run();
        });
    }

    /**
     * Kenshi's Vulkan driver: the phone's own or an imported one (game.KenshiDrivers: Turnip for Adreno, PanVK for
     * Mali). The button names the instance's choice; tapping it lists the phone's driver, the imported ones, import
     * and remove.
     */
    private void bindKenshiDriver(View view, GameInstance gi) {
        android.widget.Button button = view.findViewById(R.id.btn_kenshi_driver);
        com.kenshidroid.game.KenshiDrivers.Driver current =
                com.kenshidroid.game.KenshiDrivers.find(requireContext(), gi.settings().getKenshiVkDriver());
        button.setText(current != null ? current.name : getString(R.string.kd_system));
        button.setOnClickListener(b -> {
            // The choices: the phone's, the built-in Turnip (not on a Mali, an Adreno 710 to 720 or another GPU it cannot drive), then the imported
            // ones; only imported ones can be removed.
            List<com.kenshidroid.game.KenshiDrivers.Driver> imported =
                    com.kenshidroid.game.KenshiDrivers.list(requireContext());
            List<com.kenshidroid.game.KenshiDrivers.Driver> drivers = new java.util.ArrayList<>();
            com.kenshidroid.game.KenshiDrivers.Driver builtin = com.kenshidroid.game.KenshiDrivers.builtin(requireContext());
            if (!com.kenshidroid.game.KenshiDrivers.isTurnipOnOtherGpu(builtin)) drivers.add(builtin);
            drivers.addAll(imported);
            List<String> items = new java.util.ArrayList<>();
            items.add(getString(R.string.kd_system));
            for (com.kenshidroid.game.KenshiDrivers.Driver d : drivers) items.add(d.name);
            items.add(getString(R.string.kd_import));
            if (!imported.isEmpty()) items.add(getString(R.string.kd_remove));
            new androidx.appcompat.app.AlertDialog.Builder(requireContext())
                    .setTitle(R.string.kd_label)
                    .setItems(items.toArray(new String[0]), (dlg, which) -> {
                        if (which == 0) {
                            gi.settings().setKenshiVkDriver("");
                        } else if (which <= drivers.size()) {
                            gi.settings().setKenshiVkDriver(drivers.get(which - 1).id);
                        } else if (which == drivers.size() + 1) {
                            driverTarget = gi;
                            pickDriver.launch(new String[] { "application/zip", "application/octet-stream", "*/*" });
                            return;
                        } else {
                            removeDriver(view, gi, imported);
                            return;
                        }
                        bindKenshiDriver(view, gi);
                    })
                    .show();
        });
    }

    private void removeDriver(View view, GameInstance gi, List<com.kenshidroid.game.KenshiDrivers.Driver> drivers) {
        String[] names = new String[drivers.size()];
        for (int i = 0; i < names.length; i++) names[i] = drivers.get(i).name;
        new androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle(R.string.kd_remove)
                .setItems(names, (dlg, which) -> {
                    com.kenshidroid.game.KenshiDrivers.Driver d = drivers.get(which);
                    com.kenshidroid.game.KenshiDrivers.remove(requireContext(), d);
                    if (d.id.equals(gi.settings().getKenshiVkDriver())) gi.settings().setKenshiVkDriver("");
                    bindKenshiDriver(view, gi);
                })
                .show();
    }

    private void importDriver(android.net.Uri uri) {
        GameInstance gi = driverTarget;
        if (uri == null || gi == null || getContext() == null) return;
        android.content.Context app = requireContext().getApplicationContext();
        String name = null;
        try (android.database.Cursor c = app.getContentResolver().query(uri,
                new String[] { android.provider.OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (RuntimeException ignored) { }
        final String displayName = name;
        new Thread(() -> {
            String message;
            try {
                com.kenshidroid.game.KenshiDrivers.Driver d =
                        com.kenshidroid.game.KenshiDrivers.importFrom(app, uri, displayName);
                gi.settings().setKenshiVkDriver(d.id);
                message = app.getString(R.string.kd_imported, d.name);
            } catch (java.io.IOException e) {
                message = app.getString(R.string.kd_import_failed, e.getMessage());
            }
            final String text = message;
            android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
            ui.post(() -> {
                android.widget.Toast.makeText(app, text, android.widget.Toast.LENGTH_LONG).show();
                View root = getView();
                if (root != null) bindKenshiDriver(root, gi);
            });
        }, "DriverImport").start();
    }

    private void bindLanguage(View view, GameInstance gi) {
        boolean kenshi = gi != null && com.kenshidroid.game.KenshiEngine.isKenshi(gi);
        // Kenshi has no gamepad support in KenshiDroid yet: its mapping and the stick swap stay hidden.
        // Its Video card (GL renderer, custom Vulkan driver) is RimWorld's: Kenshi renders through MeitouClient
        // straight on the phone's own Vulkan driver, and its launch reads none of it. Dragging a finger is always
        // the left button there (a selection box), so the drag-to-pan switch has nothing to choose.
        if (kenshi) {
            bindKenshiTextures(view, gi);
            view.findViewById(R.id.card_video).setVisibility(View.GONE);
            view.findViewById(R.id.sw_drag_pan).setVisibility(View.GONE);
            view.findViewById(R.id.btn_gamepad_mapper).setVisibility(View.GONE);
            view.findViewById(R.id.sw_swap_sticks).setVisibility(View.GONE);
            // Compatibility mode sets box64's options: Kenshi runs on .NET, with no box64.
            view.findViewById(R.id.sw_compat_mode).setVisibility(View.GONE);
            view.findViewById(R.id.tv_compat_mode_hint).setVisibility(View.GONE);
        }
        view.findViewById(R.id.card_language).setVisibility(kenshi ? View.VISIBLE : View.GONE);
        if (!kenshi) return;

        java.io.File game = new java.io.File(gi.getGamePath());
        final List<String> codes = com.kenshidroid.game.KenshiLanguage.available(game);
        String current = com.kenshidroid.game.KenshiLanguage.current(game);
        if (!codes.contains(current)) codes.add(current);
        String[] labels = new String[codes.size()];
        for (int i = 0; i < codes.size(); i++) labels[i] = com.kenshidroid.game.KenshiLanguage.label(codes.get(i));

        Spinner spinner = view.findViewById(R.id.sp_language);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(codes.indexOf(current));
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View v, int position, long id) {
                String code = codes.get(position);
                if (!code.equals(com.kenshidroid.game.KenshiLanguage.current(game)))
                    com.kenshidroid.game.KenshiLanguage.set(game, code);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
    }
}
