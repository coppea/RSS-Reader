package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * B6 形状：替换原 mochi 的 `MochiCapsule` / `MochiRoundedRectangle(radius)`。
 * 形状本身与视觉无关，只是把 `RoundedCornerShape` 的调用收口到一处。
 */
private fun capsuleShape(): Shape = RoundedCornerShape(percent = 50)

/** 胶囊形（对应旧 `MochiCapsule`）。 */
val AppCapsuleShape: Shape = capsuleShape()

/** 圆角矩形（对应旧 `MochiRoundedRectangle(radius)`）：`0.dp` 即直角。 */
fun appRoundedShape(radius: Dp): Shape = RoundedCornerShape(radius)
