package com.bspblueprint.swiftget.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bspblueprint.swiftget.R
import com.bspblueprint.swiftget.ui.theme.BrandColor

/** The launcher icon drawn in the app: the white glyph on Shardly blue, in a rounded square. */
@Composable
fun AppMark(size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(BrandColor.blue)) {
        // The foreground is drawn for a 108 dp canvas whose middle 72 dp shows; scale to match.
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(size).scale(1.5f))
    }
}

