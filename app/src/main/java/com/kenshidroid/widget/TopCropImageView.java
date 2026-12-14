package com.kenshidroid.widget;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatImageView;

/**
 * Fills the view like centerCrop, but keeps the picture's top edge at the view's top edge: what does not
 * fit is cut from the bottom (and evenly from both sides). For the instance card, whose picture has its
 * subject in the upper part.
 */
public class TopCropImageView extends AppCompatImageView {

    private final Matrix matrix = new Matrix();

    public TopCropImageView(Context context) {
        this(context, null);
    }

    public TopCropImageView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setScaleType(ScaleType.MATRIX);
    }

    @Override
    protected boolean setFrame(int l, int t, int r, int b) {
        boolean changed = super.setFrame(l, t, r, b);
        place();
        return changed;
    }

    @Override
    public void setImageDrawable(Drawable drawable) {
        super.setImageDrawable(drawable);
        place();
    }

    private void place() {
        Drawable d = getDrawable();
        int vw = getWidth() - getPaddingLeft() - getPaddingRight();
        int vh = getHeight() - getPaddingTop() - getPaddingBottom();
        if (d == null || vw <= 0 || vh <= 0) return;

        int dw = d.getIntrinsicWidth(), dh = d.getIntrinsicHeight();
        if (dw <= 0 || dh <= 0) return;

        float scale = Math.max(vw / (float) dw, vh / (float) dh);
        matrix.setScale(scale, scale);
        matrix.postTranslate((vw - dw * scale) / 2f, 0f);
        setImageMatrix(matrix);
    }
}
