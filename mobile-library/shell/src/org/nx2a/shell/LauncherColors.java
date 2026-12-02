package org.nx2a.shell;

import android.content.Context;
import android.content.res.TypedArray;

final class LauncherColors {
    final int background, surface, outline, text, muted, accent, onAccent, selection, ripple, destructive;

    LauncherColors(Context context) {
        try (TypedArray colors = context.obtainStyledAttributes(R.styleable.LauncherPalette)) {
            background = colors.getColor(R.styleable.LauncherPalette_launcherBackground, 0);
            surface = colors.getColor(R.styleable.LauncherPalette_launcherSurface, 0);
            outline = colors.getColor(R.styleable.LauncherPalette_launcherOutline, 0);
            text = colors.getColor(R.styleable.LauncherPalette_launcherText, 0);
            muted = colors.getColor(R.styleable.LauncherPalette_launcherMuted, 0);
            accent = colors.getColor(R.styleable.LauncherPalette_launcherAccent, 0);
            onAccent = colors.getColor(R.styleable.LauncherPalette_launcherOnAccent, 0);
            selection = colors.getColor(R.styleable.LauncherPalette_launcherSelection, 0);
            ripple = colors.getColor(R.styleable.LauncherPalette_launcherRipple, 0);
            destructive = colors.getColor(R.styleable.LauncherPalette_launcherDestructive, 0);
        }
    }
}
