/*
 * Header Doc:
 * - Purpose: Shared Context dp/dpFloat density conversion extensions for the launcher UI package.
 * - Used by: HomeActivity, HomeAdapter, NiagaraControls, WorkspaceOverviewView, SpacePageView, SearchOverlayView, and all UI sheets/dialogs/overlays in id.sanja.launcher.ui.
 * - Dependencies: android.content.Context.
 * - Public entries: Context.dp (internal), Context.dpFloat (internal).
 * - Side effects: None (pure display-density dimension math).
 */
package id.sanja.launcher.ui

import android.content.Context

internal fun Context.dp(value: Number): Int =
    (value.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

internal fun Context.dpFloat(value: Number): Float =
    value.toFloat() * resources.displayMetrics.density
