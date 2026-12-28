package lilyflower

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class Appearance(val label: String) { System("System"), Light("White"), Dark("Charcoal") }

val ink: ColorScheme @Composable get() = MaterialTheme.colorScheme
val type: Typography @Composable get() = MaterialTheme.typography

private val dayColors = lightColorScheme(
    primary = Color(0xFFC3213D), onPrimary = Color.White,
    primaryContainer = Color(0xFFFCE7E9), onPrimaryContainer = Color(0xFFAC1530),
    secondary = Color(0xFF963A47), onSecondary = Color.White,
    inverseSurface = Color(0xFF262629), inverseOnSurface = Color(0xFFFAF8F6), inversePrimary = Color(0xFFFF98A5),
    background = Color(0xFFFFFDFC), surface = Color(0xFFFFFDFC),
    onSurface = Color(0xFF212126), onBackground = Color(0xFF212126),
    surfaceContainer = Color(0xFFF3F1F0), surfaceContainerHigh = Color(0xFFECE9E8),
    surfaceBright = Color.White, surfaceVariant = Color(0xFFF1EFEE),
    onSurfaceVariant = Color(0xFF69676C), outline = Color(0xFF8A878B), outlineVariant = Color(0xFFE7E3E1),
)

private val nightColors = darkColorScheme(
    primary = Color(0xFFFF7285), onPrimary = Color(0xFF400313),
    primaryContainer = Color(0xFF44232C), onPrimaryContainer = Color(0xFFFF8A9B),
    secondary = Color(0xFFFFB5BF), onSecondary = Color(0xFF48131F),
    inverseSurface = Color(0xFFF3F1F0), inverseOnSurface = Color(0xFF212126), inversePrimary = Color(0xFFAC1530),
    background = Color(0xFF18181B), surface = Color(0xFF18181B),
    onSurface = Color(0xFFFAF8F6), onBackground = Color(0xFFFAF8F6),
    surfaceContainer = Color(0xFF262629), surfaceContainerHigh = Color(0xFF323236),
    surfaceBright = Color(0xFF2D2D31), surfaceVariant = Color(0xFF2B2B2E),
    onSurfaceVariant = Color(0xFFB8B6BB), outline = Color(0xFF949196), outlineVariant = Color(0xFF37373B),
)

@Composable
fun LilyTheme(faces: Faces, dark: Boolean, content: @Composable () -> Unit) {
    val typography = remember(faces) {
        fun sans(size: Int, height: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
            fontFamily = faces.body, fontSize = size.sp, fontWeight = weight,
            lineHeight = height.sp, letterSpacing = (-.15).sp,
        )
        fun serif(size: Int, height: Int) = TextStyle(
            fontFamily = faces.display, fontSize = size.sp, lineHeight = height.sp,
            letterSpacing = (-.03 * size).sp,
        )
        Typography(
            displayLarge = serif(58, 62), displayMedium = serif(43, 46),
            headlineLarge = serif(36, 41), headlineMedium = serif(30, 37),
            headlineSmall = serif(24, 31), titleLarge = sans(21, 28, FontWeight.SemiBold),
            titleMedium = sans(17, 23, FontWeight.SemiBold), titleSmall = sans(15, 21, FontWeight.SemiBold),
            bodyLarge = sans(16, 24), bodyMedium = sans(15, 22), bodySmall = sans(13, 19),
            labelLarge = sans(15, 20, FontWeight.SemiBold), labelMedium = sans(13, 17, FontWeight.Medium),
            labelSmall = sans(12, 16, FontWeight.SemiBold),
        )
    }
    MaterialTheme(colorScheme = if (dark) nightColors else dayColors, typography = typography) {
        ProvideTextStyle(type.bodyMedium, content)
    }
}

private val petals = PathParser().parsePathString(
    "M30,1 C18,13 21,26 30,35 C39,26 42,13 30,1 Z " +
        "M4,13 C4,29 13,41 28,43 C26,29 18,18 4,13 Z " +
        "M56,13 C56,29 47,41 32,43 C34,29 42,18 56,13 Z " +
        "M0,37 C6,51 19,56 29,48 C21,44 12,38 0,37 Z " +
        "M60,37 C54,51 41,56 31,48 C39,44 48,38 60,37 Z",
).toPath()

@Composable
fun Blossom(edge: Dp) {
    val red = ink.primary
    Canvas(Modifier.size(edge)) {
        scale(size.width / 60f, pivot = androidx.compose.ui.geometry.Offset.Zero) { drawPath(petals, red) }
    }
}

@Composable
fun Wordmark(compact: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Blossom(if (compact) 30.dp else 35.dp)
        Text("Lilyflower", style = type.headlineMedium, fontSize = if (compact) 23.sp else 27.sp,
            letterSpacing = (-1.1).sp, maxLines = 1)
    }
}

private val heart = PathParser().parsePathString(
    "M12,21.5 C10,19.5 1,14 1,7.7 C1,1.7 8.3,0.1 12,5 C15.7,0.1 23,1.7 23,7.7 C23,14 14,19.5 12,21.5 Z",
).toPath()

@Composable
fun FilledHeart(edge: Dp, tint: Color) {
    Canvas(Modifier.size(edge)) {
        scale(size.width / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) { drawPath(heart, tint) }
    }
}

@Composable
fun Action(
    icon: ImageVector, label: String, modifier: Modifier = Modifier, tint: Color = ink.onSurface,
    background: Color = Color.Transparent, size: Dp = 22.dp, onClick: () -> Unit,
) {
    IconButton(onClick, modifier = modifier, colors = IconButtonDefaults.iconButtonColors(containerColor = background)) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(size))
    }
}

@Composable
fun Pill(text: String, selected: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    val tint = if (selected) ink.onPrimaryContainer else ink.onSurface
    Row(
        Modifier.heightIn(min = 42.dp).clip(CircleShape)
            .background(if (selected) ink.primaryContainer else ink.surfaceContainer)
            .semantics { this.selected = selected }
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 15.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(16.dp), tint)
        Text(text, style = type.labelMedium, color = tint)
    }
}

@Composable
fun EmptyMessage(icon: ImageVector, title: String, copy: String, button: String? = null, action: () -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(62.dp).background(ink.primaryContainer, RoundedCornerShape(22.dp)), Alignment.Center) {
            Icon(icon, null, Modifier.size(28.dp), tint = ink.primary)
        }
        Spacer(Modifier.height(18.dp))
        Text(title, style = type.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(7.dp))
        Text(copy, style = type.bodyMedium, color = ink.onSurfaceVariant,
            modifier = Modifier.widthIn(max = 340.dp), textAlign = TextAlign.Center)
        if (button != null) {
            Spacer(Modifier.height(12.dp))
            TextButton(action) { Text(button) }
        }
    }
}
