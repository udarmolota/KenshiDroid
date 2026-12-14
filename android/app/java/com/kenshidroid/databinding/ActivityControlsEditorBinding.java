package com.kenshidroid.databinding;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.kenshidroid.R;

/**
 * The views of res/layout/activity_controls_editor.xml by id, with the shape of an Android view-binding class
 * (ValDroid's editor is written against the generated one; this project has no Gradle to generate it).
 * Written from the layout: a new id in the layout needs its field here.
 */
public final class ActivityControlsEditorBinding {
    private final android.widget.FrameLayout rootView;

    @NonNull public final android.widget.ImageView controlsEditorBgIv;
    @NonNull public final com.kenshidroid.controls.InputControlsView inputControlsV;
    @NonNull public final android.widget.LinearLayout editorToolbarLl;
    @NonNull public final android.widget.TextView editorToolbarGrip;
    @NonNull public final android.widget.Button addBtn;
    @NonNull public final android.widget.Button layoutsBtn;
    @NonNull public final android.widget.Button bgSetBtn;
    @NonNull public final android.widget.Button bgClearBtn;
    @NonNull public final android.widget.ToggleButton gridTb;
    @NonNull public final android.widget.Button doneBtn;
    @NonNull public final com.google.android.material.card.MaterialCardView controlElementSettingsCv;
    @NonNull public final android.widget.ScrollView controlElementSettingsSv;
    @NonNull public final androidx.constraintlayout.widget.ConstraintLayout controlElementSettingsCl;
    @NonNull public final android.widget.TextView elementScaleTv;
    @NonNull public final android.widget.TextView elementScalePercentTv;
    @NonNull public final android.widget.SeekBar elementScaleSb;
    @NonNull public final android.widget.TextView elementTransparencyTv;
    @NonNull public final android.widget.TextView elementOpacityPercentTv;
    @NonNull public final android.widget.Button elementOpacityAllBtn;
    @NonNull public final android.widget.SeekBar elementOpacitySb;
    @NonNull public final android.widget.CheckBox elementDragLookCb;
    @NonNull public final android.widget.CheckBox elementDragLookTouchpadCb;
    @NonNull public final android.widget.TextView elementSensitivityTv;
    @NonNull public final android.widget.TextView elementSensitivityPercentTv;
    @NonNull public final android.widget.SeekBar elementSensitivitySb;
    @NonNull public final android.widget.CheckBox elementFloatingCb;
    @NonNull public final android.widget.CheckBox elementSwipeLookCb;
    @NonNull public final android.widget.TextView elementFloatZoneTv;
    @NonNull public final android.widget.TextView elementFloatZonePercentTv;
    @NonNull public final android.widget.SeekBar elementFloatZoneSb;
    @NonNull public final android.widget.CheckBox elementTapClickCb;
    @NonNull public final android.widget.LinearLayout elementToggleTextRowLl;
    @NonNull public final android.widget.TextView elementTextTv;
    @NonNull public final android.widget.TextView elementTogglingTv;
    @NonNull public final android.widget.LinearLayout elementToggleTextFieldsLl;
    @NonNull public final android.widget.EditText elementTextEt;
    @NonNull public final android.widget.CheckBox elementTogglingCb;
    @NonNull public final android.widget.TextView elementIconTv;
    @NonNull public final android.widget.Spinner elementIconS;
    @NonNull public final android.widget.TextView elementStyleTv;
    @NonNull public final android.widget.Spinner elementStyleS;
    @NonNull public final android.widget.Button elementStyleAllBtn;
    @NonNull public final android.widget.Button elementCustomIconB;
    @NonNull public final android.widget.Button elementPackIconB;
    @NonNull public final android.widget.CheckBox elementIconNoTintCb;
    @NonNull public final android.widget.TextView elementInputTypeTv;
    @NonNull public final android.widget.Spinner elementInputTypeS;
    @NonNull public final android.widget.TextView elementBindingsTv;
    @NonNull public final android.widget.ImageButton elementBindingsAddIb;
    @NonNull public final android.widget.LinearLayout elementBindingsContainerLl;
    @NonNull public final androidx.constraintlayout.widget.ConstraintLayout elementDirectionalBindingsCl;
    @NonNull public final android.widget.TextView elementBindingLeftTv;
    @NonNull public final android.widget.Spinner elementBindingLeftS;
    @NonNull public final android.widget.TextView elementBindingUpTv;
    @NonNull public final android.widget.Spinner elementBindingUpS;
    @NonNull public final android.widget.TextView elementBindingRightTv;
    @NonNull public final android.widget.Spinner elementBindingRightS;
    @NonNull public final android.widget.TextView elementBindingDownTv;
    @NonNull public final android.widget.Spinner elementBindingDownS;
    @NonNull public final android.widget.TextView elementStickBindingTv;
    @NonNull public final android.widget.Spinner elementStickBindingS;
    @NonNull public final android.widget.Button elementDeleteB;

    private ActivityControlsEditorBinding(@NonNull android.widget.FrameLayout rootView) {
        this.rootView = rootView;
        this.controlsEditorBgIv = rootView.findViewById(R.id.controls_editor_bg_iv);
        this.inputControlsV = rootView.findViewById(R.id.input_controls_v);
        this.editorToolbarLl = rootView.findViewById(R.id.editor_toolbar_ll);
        this.editorToolbarGrip = rootView.findViewById(R.id.editor_toolbar_grip);
        this.addBtn = rootView.findViewById(R.id.add_btn);
        this.layoutsBtn = rootView.findViewById(R.id.layouts_btn);
        this.bgSetBtn = rootView.findViewById(R.id.bg_set_btn);
        this.bgClearBtn = rootView.findViewById(R.id.bg_clear_btn);
        this.gridTb = rootView.findViewById(R.id.grid_tb);
        this.doneBtn = rootView.findViewById(R.id.done_btn);
        this.controlElementSettingsCv = rootView.findViewById(R.id.control_element_settings_cv);
        this.controlElementSettingsSv = rootView.findViewById(R.id.control_element_settings_sv);
        this.controlElementSettingsCl = rootView.findViewById(R.id.control_element_settings_cl);
        this.elementScaleTv = rootView.findViewById(R.id.element_scale_tv);
        this.elementScalePercentTv = rootView.findViewById(R.id.element_scale_percent_tv);
        this.elementScaleSb = rootView.findViewById(R.id.element_scale_sb);
        this.elementTransparencyTv = rootView.findViewById(R.id.element_transparency_tv);
        this.elementOpacityPercentTv = rootView.findViewById(R.id.element_opacity_percent_tv);
        this.elementOpacityAllBtn = rootView.findViewById(R.id.element_opacity_all_btn);
        this.elementOpacitySb = rootView.findViewById(R.id.element_opacity_sb);
        this.elementDragLookCb = rootView.findViewById(R.id.element_drag_look_cb);
        this.elementDragLookTouchpadCb = rootView.findViewById(R.id.element_drag_look_touchpad_cb);
        this.elementSensitivityTv = rootView.findViewById(R.id.element_sensitivity_tv);
        this.elementSensitivityPercentTv = rootView.findViewById(R.id.element_sensitivity_percent_tv);
        this.elementSensitivitySb = rootView.findViewById(R.id.element_sensitivity_sb);
        this.elementFloatingCb = rootView.findViewById(R.id.element_floating_cb);
        this.elementSwipeLookCb = rootView.findViewById(R.id.element_swipe_look_cb);
        this.elementFloatZoneTv = rootView.findViewById(R.id.element_float_zone_tv);
        this.elementFloatZonePercentTv = rootView.findViewById(R.id.element_float_zone_percent_tv);
        this.elementFloatZoneSb = rootView.findViewById(R.id.element_float_zone_sb);
        this.elementTapClickCb = rootView.findViewById(R.id.element_tap_click_cb);
        this.elementToggleTextRowLl = rootView.findViewById(R.id.element_toggle_text_row_ll);
        this.elementTextTv = rootView.findViewById(R.id.element_text_tv);
        this.elementTogglingTv = rootView.findViewById(R.id.element_toggling_tv);
        this.elementToggleTextFieldsLl = rootView.findViewById(R.id.element_toggle_text_fields_ll);
        this.elementTextEt = rootView.findViewById(R.id.element_text_et);
        this.elementTogglingCb = rootView.findViewById(R.id.element_toggling_cb);
        this.elementIconTv = rootView.findViewById(R.id.element_icon_tv);
        this.elementIconS = rootView.findViewById(R.id.element_icon_s);
        this.elementStyleTv = rootView.findViewById(R.id.element_style_tv);
        this.elementStyleS = rootView.findViewById(R.id.element_style_s);
        this.elementStyleAllBtn = rootView.findViewById(R.id.element_style_all_btn);
        this.elementCustomIconB = rootView.findViewById(R.id.element_custom_icon_b);
        this.elementPackIconB = rootView.findViewById(R.id.element_pack_icon_b);
        this.elementIconNoTintCb = rootView.findViewById(R.id.element_icon_no_tint_cb);
        this.elementInputTypeTv = rootView.findViewById(R.id.element_input_type_tv);
        this.elementInputTypeS = rootView.findViewById(R.id.element_input_type_s);
        this.elementBindingsTv = rootView.findViewById(R.id.element_bindings_tv);
        this.elementBindingsAddIb = rootView.findViewById(R.id.element_bindings_add_ib);
        this.elementBindingsContainerLl = rootView.findViewById(R.id.element_bindings_container_ll);
        this.elementDirectionalBindingsCl = rootView.findViewById(R.id.element_directional_bindings_cl);
        this.elementBindingLeftTv = rootView.findViewById(R.id.element_binding_left_tv);
        this.elementBindingLeftS = rootView.findViewById(R.id.element_binding_left_s);
        this.elementBindingUpTv = rootView.findViewById(R.id.element_binding_up_tv);
        this.elementBindingUpS = rootView.findViewById(R.id.element_binding_up_s);
        this.elementBindingRightTv = rootView.findViewById(R.id.element_binding_right_tv);
        this.elementBindingRightS = rootView.findViewById(R.id.element_binding_right_s);
        this.elementBindingDownTv = rootView.findViewById(R.id.element_binding_down_tv);
        this.elementBindingDownS = rootView.findViewById(R.id.element_binding_down_s);
        this.elementStickBindingTv = rootView.findViewById(R.id.element_stick_binding_tv);
        this.elementStickBindingS = rootView.findViewById(R.id.element_stick_binding_s);
        this.elementDeleteB = rootView.findViewById(R.id.element_delete_b);
    }

    @NonNull
    public android.widget.FrameLayout getRoot() {
        return rootView;
    }

    @NonNull
    public static ActivityControlsEditorBinding inflate(@NonNull LayoutInflater inflater) {
        return inflate(inflater, null, false);
    }

    @NonNull
    public static ActivityControlsEditorBinding inflate(@NonNull LayoutInflater inflater, @Nullable ViewGroup parent, boolean attachToParent) {
        View root = inflater.inflate(R.layout.activity_controls_editor, parent, false);
        if (attachToParent) parent.addView(root);
        return new ActivityControlsEditorBinding((android.widget.FrameLayout) root);
    }
}
