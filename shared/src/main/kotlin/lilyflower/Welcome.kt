package lilyflower

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun Welcome(platform: Platform, dark: Boolean, changeTheme: () -> Unit, preview: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 830.dp && maxHeight >= 490.dp
        val low = maxHeight < 715.dp
        val height = maxHeight
        val side = if (wide) 48.dp else 22.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = height)) {
            Row(Modifier.fillMaxWidth().padding(start = side, end = side - 6.dp, top = if (wide) 28.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Wordmark()
                Spacer(Modifier.weight(1f))
                Action(if (dark) Lucide.Sun else Lucide.Moon, if (dark) "Use white theme" else "Use charcoal theme",
                    background = ink.surfaceContainer, size = 20.dp, onClick = changeTheme)
            }
            if (wide) {
                Row(Modifier.heightIn(min = (height - 110.dp).coerceAtLeast(450.dp))
                    .fillMaxWidth().padding(horizontal = side),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Box(Modifier.weight(1f).widthIn(max = 500.dp), contentAlignment = Alignment.Center) {
                        WelcomeCopy(platform, true, false, preview)
                    }
                    Box(Modifier.weight(1.15f).widthIn(max = 670.dp)) { Collage(platform) }
                }
            } else {
                val width = if (low) 330.dp else 458.dp
                Column(Modifier.fillMaxWidth().heightIn(min = (height - 68.dp).coerceAtLeast(0.dp))
                    .padding(bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center) {
                    Box(Modifier.padding(top = 12.dp).widthIn(max = width)) { Collage(platform) }
                    Spacer(Modifier.height(if (low) 16.dp else 32.dp))
                    WelcomeCopy(platform, false, low, preview)
                }
            }
        }
    }
}

@Composable
private fun WelcomeCopy(platform: Platform, wide: Boolean, low: Boolean, preview: () -> Unit) {
    val textAlign = if (wide) TextAlign.Start else TextAlign.Center
    val heading = when {
        wide -> type.displayLarge
        low -> type.headlineLarge
        else -> type.displayMedium
    }
    Column(
        Modifier.widthIn(max = if (wide) 480.dp else 430.dp).padding(horizontal = if (wide) 8.dp else 24.dp),
        horizontalAlignment = if (wide) Alignment.Start else Alignment.CenterHorizontally,
    ) {
        Text("Your photos,", style = heading, textAlign = textAlign)
        Text("in your words.", style = heading, fontStyle = FontStyle.Italic, color = ink.primary, textAlign = textAlign)
        Spacer(Modifier.height(if (low) 12.dp else 18.dp))
        Text(
            "Find photos and videos by describing a scene. Everything stays on this device.",
            color = ink.onSurfaceVariant, textAlign = textAlign,
            style = if (wide) type.bodyLarge.copy(fontSize = 18.sp, lineHeight = 28.sp) else type.bodyLarge,
            modifier = Modifier.widthIn(max = if (wide) 380.dp else 320.dp),
        )
        Spacer(Modifier.height(if (low) 20.dp else 32.dp))
        Button(
            onClick = platform::requestAccess,
            modifier = Modifier.widthIn(max = if (wide) 296.dp else 345.dp).fillMaxWidth().heightIn(min = 56.dp),
        ) {
            Text(if (platform.desktop) "Choose a folder" else "Open my gallery", style = type.titleMedium)
            Spacer(Modifier.width(12.dp))
            Icon(Lucide.ArrowRight, null, Modifier.size(20.dp))
        }
        Spacer(Modifier.height(6.dp))
        TextButton(onClick = preview, modifier = Modifier.widthIn(max = if (wide) 296.dp else 345.dp).fillMaxWidth()) {
            Text("Explore sample gallery", color = ink.onSurface, style = type.labelLarge)
        }
    }
}

@Composable
private fun Collage(platform: Platform) {
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1.38f), contentAlignment = Alignment.Center) {
        val w = maxWidth
        @Composable
        fun Print(id: Int, width: Float, x: Float, y: Float, angle: Float) {
            val bitmap by produceState<ImageBitmap?>(null, id) {
                value = withContext(Dispatchers.IO) {
                    runCatching { platform.decode(platform.sampleItem(id), 850, full = true) }.getOrNull()
                }
            }
            val rounded = RoundedCornerShape(w * .05f)
            val inner = RoundedCornerShape(w * .038f)
            Box(Modifier.offset(w * x, w * y).rotate(angle).width(w * width)
                .aspectRatio(.765f).shadow(10.dp, rounded).background(Color.White, rounded)
                .padding(w * .013f).clip(inner).background(ink.surfaceContainer)) {
                val anchor = when (id) {
                    124 -> -.55f
                    177 -> -.42f
                    else -> 0f
                }
                bitmap?.let {
                    Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = BiasAlignment(anchor, 0f))
                }
            }
        }
        Print(124, .38f, -.246f, .023f, -14f)
        Print(177, .38f, .242f, .014f, 13f)
        Print(106, .43f, -.008f, -.01f, -3.5f)
        val red = ink.primary
        Canvas(Modifier.fillMaxSize()) {
            fun star(x: Float, y: Float, radius: Float) {
                val r = size.width * radius
                val cx = size.width * x
                val cy = size.height * y
                drawPath(Path().apply {
                    moveTo(cx, cy - r)
                    quadraticTo(cx + r * .12f, cy - r * .12f, cx + r * .79f, cy)
                    quadraticTo(cx + r * .12f, cy + r * .12f, cx, cy + r)
                    quadraticTo(cx - r * .12f, cy + r * .12f, cx - r * .79f, cy)
                    quadraticTo(cx - r * .12f, cy - r * .12f, cx, cy - r)
                    close()
                }, red)
            }
            star(.162f, .107f, .042f)
            star(.226f, .059f, .019f)
            star(.876f, .944f, .035f)
        }
    }
}
