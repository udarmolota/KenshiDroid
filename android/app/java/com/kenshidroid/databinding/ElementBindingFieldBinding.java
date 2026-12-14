package com.kenshidroid.databinding;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.kenshidroid.R;

/**
 * The views of res/layout/element_binding_field.xml by id, with the shape of an Android view-binding class
 * (ValDroid's editor is written against the generated one; this project has no Gradle to generate it).
 * Written from the layout: a new id in the layout needs its field here.
 */
public final class ElementBindingFieldBinding {
    private final androidx.constraintlayout.widget.ConstraintLayout rootView;

    @NonNull public final android.widget.Spinner elementBindingS;
    @NonNull public final android.widget.ImageButton elementBindingDeleteIb;

    private ElementBindingFieldBinding(@NonNull androidx.constraintlayout.widget.ConstraintLayout rootView) {
        this.rootView = rootView;
        this.elementBindingS = rootView.findViewById(R.id.element_binding_s);
        this.elementBindingDeleteIb = rootView.findViewById(R.id.element_binding_delete_ib);
    }

    @NonNull
    public androidx.constraintlayout.widget.ConstraintLayout getRoot() {
        return rootView;
    }

    @NonNull
    public static ElementBindingFieldBinding inflate(@NonNull LayoutInflater inflater) {
        return inflate(inflater, null, false);
    }

    @NonNull
    public static ElementBindingFieldBinding inflate(@NonNull LayoutInflater inflater, @Nullable ViewGroup parent, boolean attachToParent) {
        View root = inflater.inflate(R.layout.element_binding_field, parent, false);
        if (attachToParent) parent.addView(root);
        return new ElementBindingFieldBinding((androidx.constraintlayout.widget.ConstraintLayout) root);
    }
}
