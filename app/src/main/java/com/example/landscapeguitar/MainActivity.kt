package com.example.landscapeguitar

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

private data class ActiveFinger(
    val stringIdx: Int,
    val normX: Float
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RustAudioEngine.start()

        setContent {
            DisposableEffect(Unit) {
                onDispose { RustAudioEngine.stop() }
            }
            GuitarFretboardScreen()
        }
    }
}

@Composable
private fun GuitarFretboardScreen() {
    val numStrings = 6
    val numFrets = 15
    val markerFrets = setOf(3, 5, 7, 9, 12, 15)
    var glideSpeed by remember { mutableFloatStateOf(16f) }
    val activeTouches = remember { mutableStateMapOf<Int, ActiveFinger>() }

    fun yToString(y: Float, height: Float): Int {
        if (height <= 0f) return 0
        val band = height / numStrings
        return (y / band).toInt().coerceIn(0, numStrings - 1)
    }

    fun xToNorm(x: Float, width: Float): Float {
        if (width <= 0f) return 0f
        return (x / width).coerceIn(0f, 1f)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF14110F))
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Slide Glide: ${glideSpeed.toInt()}",
                color = Color(0xFFF3E5AB)
            )
            Slider(
                value = glideSpeed,
                onValueChange = { glideSpeed = it },
                valueRange = 5f..36f,
                modifier = Modifier.weight(1f)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF2B1A10))
                .pointerInput(glideSpeed) {
                    detectTapGestures(
                        onPress = { offset ->
                            val sIdx = yToString(offset.y, size.height.toFloat())
                            val nx = xToNorm(offset.x, size.width.toFloat())
                            val freq = RustAudioEngine.frequencyAtPosition(sIdx, nx, numFrets)
                            activeTouches[0] = ActiveFinger(sIdx, nx)
                            RustAudioEngine.nativePluck(sIdx, freq, 0.85f)
                            tryAwaitRelease()
                            activeTouches.remove(0)
                            RustAudioEngine.nativeReleaseString(sIdx)
                        }
                    )
                }
                .pointerInput(glideSpeed) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            val sIdx = yToString(offset.y, size.height.toFloat())
                            val nx = xToNorm(offset.x, size.width.toFloat())
                            val freq = RustAudioEngine.frequencyAtPosition(sIdx, nx, numFrets)
                            activeTouches[1] = ActiveFinger(sIdx, nx)
                            RustAudioEngine.nativePluck(sIdx, freq, 0.9f)
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val prev = activeTouches[1]
                            val newS = yToString(change.position.y, size.height.toFloat())
                            val newX = xToNorm(change.position.x, size.width.toFloat())
                            val freq = RustAudioEngine.frequencyAtPosition(newS, newX, numFrets)

                            if (prev != null && prev.stringIdx != newS) {
                                RustAudioEngine.nativeReleaseString(prev.stringIdx)
                                RustAudioEngine.nativePluck(newS, freq, 0.85f)
                            } else {
                                RustAudioEngine.nativeSlideTo(newS, freq, glideSpeed)
                            }
                            activeTouches[1] = ActiveFinger(newS, newX)
                        },
                        onDragEnd = {
                            activeTouches.remove(1)?.let {
                                RustAudioEngine.nativeReleaseString(it.stringIdx)
                            }
                        },
                        onDragCancel = {
                            activeTouches.remove(1)?.let {
                                RustAudioEngine.nativeReleaseString(it.stringIdx)
                            }
                        }
                    )
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val bandH = h / numStrings

                for (fret in 1..numFrets) {
                    val fx = w * (fret.toFloat() / numFrets)
                    drawLine(
                        color = Color(0xFF9E9E9E),
                        start = Offset(fx, 0f),
                        end = Offset(fx, h),
                        strokeWidth = if (fret == 1) 5f else 2.5f
                    )
                    if (fret in markerFrets) {
                        val prevX = w * ((fret - 1).toFloat() / numFrets)
                        val midX = (prevX + fx) * 0.5f
                        drawCircle(
                            color = Color(0x55F3E5AB),
                            radius = 12f,
                            center = Offset(midX, h * 0.5f)
                        )
                    }
                }

                for (s in 0 until numStrings) {
                    val sy = bandH * (s + 0.5f)
                    val isActive = activeTouches.values.any { it.stringIdx == s }
                    drawLine(
                        color = if (isActive) Color(0xFFFFD54F) else Color(0xFFD7CCC8),
                        start = Offset(0f, sy),
                        end = Offset(w, sy),
                        strokeWidth = 2f + s * 0.8f
                    )
                }

                activeTouches.values.forEach { finger ->
                    val sy = bandH * (finger.stringIdx + 0.5f)
                    val sx = w * finger.normX
                    drawCircle(
                        color = Color(0xFFFF7043),
                        radius = 22f,
                        center = Offset(sx, sy)
                    )
                }
            }
        }
    }
}
