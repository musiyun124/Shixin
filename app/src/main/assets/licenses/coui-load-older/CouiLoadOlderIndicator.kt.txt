/*
 * Adapted from COUI-Kit v17.0.1 LoadingDialog.kt (private LoadingIndicator).
 * Source: https://github.com/ItosEO/COUI-Kit/blob/v17.0.1/coui/src/main/java/com/itos/coui/dialog/LoadingDialog.kt
 * Copyright: COUI-Kit contributors (the upstream source file has no separate copyright header;
 * the project NOTICE declares its own source code under MPL-2.0).
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Modifications for Shixin (2026-12-22):
 * - Extracted the private LoadingIndicator into a standalone inline composable.
 * - Replaced the fixed white/black color and 36dp canvas with caller-provided color/modifier.
 * - Kept the official timing curve, period, keyframes, trim/rotation math and drawArc method.
 * - Removed dialog chrome; the caller only composes this while loading is true.
 */
package app.shixin.mail

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.util.lerp

private object CouiLoadOlderDefaults {
    const val durationMillis = 1267
    const val lastKeyframe = 75f
    const val shortestArcKeyframe = 37f
    val trimFirst = CubicBezierEasing(.167f, .167f, .833f, 1f)
    val trimSecond = CubicBezierEasing(.167f, 0f, .833f, .833f)
}

@Composable
internal fun CouiLoadOlderIndicator(modifier: Modifier = Modifier, color: Color) {
    val frame = rememberInfiniteTransition(label = "LoadOlder").animateFloat(
        initialValue = 0f,
        targetValue = CouiLoadOlderDefaults.lastKeyframe + 1f,
        animationSpec = infiniteRepeatable(
            tween(CouiLoadOlderDefaults.durationMillis, easing = LinearEasing)
        ),
        label = "Frame",
    )
    Canvas(modifier) {
        val current = frame.value.coerceAtMost(CouiLoadOlderDefaults.lastKeyframe)
        val middle = CouiLoadOlderDefaults.shortestArcKeyframe
        val trim: Float
        val offset: Float
        if (current <= middle) {
            val progress = current / middle
            trim = lerp(.24f, .86f, CouiLoadOlderDefaults.trimFirst.transform(progress))
            offset = lerp(-90f, -41f, progress)
        } else {
            val progress = (current - middle) / (CouiLoadOlderDefaults.lastKeyframe - middle)
            trim = lerp(.86f, .24f, CouiLoadOlderDefaults.trimSecond.transform(progress))
            offset = lerp(-41f, 270f, progress)
        }
        val rotation = lerp(90f, 450f, current / CouiLoadOlderDefaults.lastKeyframe)
        val diameter = size.minDimension * (78f / 84f)
        drawArc(
            color = color,
            startAngle = rotation + offset + trim * 360f,
            sweepAngle = (1f - trim) * 360f,
            useCenter = false,
            topLeft = center - Offset(diameter / 2f, diameter / 2f),
            size = Size(diameter, diameter),
            alpha = 216f / 255f,
            style = Stroke(width = size.minDimension * (6f / 84f)),
        )
    }
}
