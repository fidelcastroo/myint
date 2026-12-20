package com.myintplus.ui.mobile.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.myintplus.handler.AppIconManager

/**
 * Dynamic in-app myint logo synchronized with the active launcher icon alias selected in Settings.
 */
@Composable
fun SelectedAppLogo(
    modifier: Modifier = Modifier,
    contentDescriptionText: String? = null,
) {
    val selectedIcon by AppIconManager.selectedIcon.collectAsStateWithLifecycle()
    val semanticModifier = if (!contentDescriptionText.isNullOrBlank()) {
        modifier.semantics { contentDescription = contentDescriptionText }
    } else {
        modifier
    }
    LauncherIconPreviewGlyph(
        preset = selectedIcon,
        modifier = semanticModifier,
    )
}
