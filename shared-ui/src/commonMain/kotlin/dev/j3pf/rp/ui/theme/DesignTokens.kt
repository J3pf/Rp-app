package dev.j3pf.rp.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.j3pf.rp.ui.shared.resources.Res
import dev.j3pf.rp.ui.shared.resources.jetbrains_mono_medium
import dev.j3pf.rp.ui.shared.resources.jetbrains_mono_regular
import dev.j3pf.rp.ui.shared.resources.jetbrains_mono_semibold
import dev.j3pf.rp.ui.shared.resources.plus_jakarta_sans_bold
import dev.j3pf.rp.ui.shared.resources.plus_jakarta_sans_medium
import dev.j3pf.rp.ui.shared.resources.plus_jakarta_sans_regular
import dev.j3pf.rp.ui.shared.resources.plus_jakarta_sans_semibold
import org.jetbrains.compose.resources.Font

/** Escala de espaciado coherente y armoniosa para todo RP. */
object RpSpacing {
    val xxs: Dp = 2.dp
    val xs: Dp = 4.dp
    val sm: Dp = 8.dp
    val md: Dp = 12.dp
    val lg: Dp = 16.dp
    val xl: Dp = 20.dp
    val xxl: Dp = 24.dp
    val xxxl: Dp = 32.dp

    val screenPadding: Dp = 16.dp
    val cardPadding: Dp = 16.dp
    val itemSpacing: Dp = 10.dp
}

/** Escala de formas redondeadas elegantes y modernas. */
object RpShapes {
    val extraSmall = RoundedCornerShape(6.dp)
    val small = RoundedCornerShape(10.dp)
    val medium = RoundedCornerShape(16.dp)
    val large = RoundedCornerShape(20.dp)
    val extraLarge = RoundedCornerShape(28.dp)
    val pill = RoundedCornerShape(999.dp)
    val cardCornerRadius: Dp = 14.dp
    val card = RoundedCornerShape(cardCornerRadius)
    val sheet = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    val bubbleUser = RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp)
    val bubbleAgent = RoundedCornerShape(20.dp, 20.dp, 20.dp, 4.dp)
}

/** Escala de formas Material 3 unificada con RpShapes. */
val RpMaterialShapes: Shapes =
    Shapes(
        extraSmall = RpShapes.extraSmall,
        small = RpShapes.small,
        medium = RpShapes.medium,
        large = RpShapes.large,
        extraLarge = RpShapes.extraLarge,
    )

private val BaseTypography = Typography()

/** Tipografía refinada con tracking ajustado, interlineado limpio y cifras tabulares en métricas. */
fun buildRpTypography(sansFamily: FontFamily = FontFamily.SansSerif): Typography =
    BaseTypography.copy(
        displayLarge = BaseTypography.displayLarge.copy(fontFamily = sansFamily),
        displayMedium = BaseTypography.displayMedium.copy(fontFamily = sansFamily),
        displaySmall = BaseTypography.displaySmall.copy(fontFamily = sansFamily),
        headlineLarge = BaseTypography.headlineLarge.copy(fontFamily = sansFamily, fontWeight = FontWeight.Bold),
        headlineMedium =
            BaseTypography.headlineMedium.copy(
                fontFamily = sansFamily,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp,
                lineHeight = 32.sp,
            ),
        headlineSmall =
            BaseTypography.headlineSmall.copy(
                fontFamily = sansFamily,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                lineHeight = 28.sp,
            ),
        titleLarge = BaseTypography.titleLarge.copy(fontFamily = sansFamily, fontWeight = FontWeight.Bold),
        titleMedium =
            BaseTypography.titleMedium.copy(
                fontFamily = sansFamily,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.2).sp,
                lineHeight = 22.sp,
            ),
        titleSmall =
            BaseTypography.titleSmall.copy(
                fontFamily = sansFamily,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.1).sp,
            ),
        bodyLarge = BaseTypography.bodyLarge.copy(fontFamily = sansFamily),
        bodyMedium =
            BaseTypography.bodyMedium.copy(
                fontFamily = sansFamily,
                lineHeight = 20.sp,
                letterSpacing = 0.sp,
            ),
        bodySmall =
            BaseTypography.bodySmall.copy(
                fontFamily = sansFamily,
                lineHeight = 18.sp,
                letterSpacing = 0.05.sp,
            ),
        labelLarge =
            BaseTypography.labelLarge.copy(
                fontFamily = sansFamily,
                fontFeatureSettings = "tnum",
                letterSpacing = 0.sp,
            ),
        labelMedium =
            BaseTypography.labelMedium.copy(
                fontFamily = sansFamily,
                fontFeatureSettings = "tnum",
                letterSpacing = 0.1.sp,
            ),
        labelSmall =
            BaseTypography.labelSmall.copy(
                fontFamily = sansFamily,
                fontFeatureSettings = "tnum",
                letterSpacing = 0.2.sp,
            ),
    )

val RpTypography: Typography = buildRpTypography()

val LocalRpMonoFontFamily = staticCompositionLocalOf<FontFamily> { FontFamily.Monospace }

@Composable
fun rememberRpFontFamilies(): Pair<FontFamily, FontFamily> {
    val sansRegular = Font(Res.font.plus_jakarta_sans_regular, FontWeight.Normal)
    val sansMedium = Font(Res.font.plus_jakarta_sans_medium, FontWeight.Medium)
    val sansSemiBold = Font(Res.font.plus_jakarta_sans_semibold, FontWeight.SemiBold)
    val sansBold = Font(Res.font.plus_jakarta_sans_bold, FontWeight.Bold)
    val monoRegular = Font(Res.font.jetbrains_mono_regular, FontWeight.Normal)
    val monoMedium = Font(Res.font.jetbrains_mono_medium, FontWeight.Medium)
    val monoSemiBold = Font(Res.font.jetbrains_mono_semibold, FontWeight.SemiBold)
    return remember(sansRegular, sansMedium, sansSemiBold, sansBold, monoRegular, monoMedium, monoSemiBold) {
        FontFamily(sansRegular, sansMedium, sansSemiBold, sansBold) to
            FontFamily(monoRegular, monoMedium, monoSemiBold)
    }
}

/** Colores semánticos adaptados al contraste del fondo (claro u oscuro). */
data class RpSemanticColors(
    val danger: Color,
    val warning: Color,
    val success: Color,
    val working: Color,
    val onWarning: Color,
)

private val DarkSemanticColors =
    RpSemanticColors(
        danger = Color(0xFFFF6E6E),
        warning = Color(0xFFFFC14D),
        success = Color(0xFF4ADE80),
        working = Color(0xFF38BDF8),
        onWarning = Color(0xFF1F1600),
    )

private val LightSemanticColors =
    RpSemanticColors(
        danger = RpColors.danger,
        warning = RpColors.warning,
        success = RpColors.success,
        working = Color(0xFF0284C7),
        onWarning = Color.White,
    )

val ColorScheme.rpSemantic: RpSemanticColors
    get() = if (background.luminance() < 0.5f) DarkSemanticColors else LightSemanticColors

/** Superficies y separadores derivados del tema para jerarquía visual Dark Precision sin ruido. */
data class RpSurfaceTokens(
    val elevatedDeck: Color,
    val insetBlock: Color,
    val hairline: Color,
    val activeCard: Color = elevatedDeck,
    val idleCard: Color = insetBlock,
    val topHighlight: Color = hairline,
)

internal fun computeRpSurfaceTokens(
    scheme: ColorScheme,
    isDark: Boolean = scheme.background.luminance() < 0.5f,
): RpSurfaceTokens =
    RpSurfaceTokens(
        elevatedDeck = lerp(scheme.surface, scheme.surfaceVariant, if (isDark) 0.24f else 0.20f),
        insetBlock = lerp(scheme.surface, scheme.background, if (isDark) 0.46f else 0.35f),
        hairline = scheme.outlineVariant.copy(alpha = if (isDark) 0.58f else 0.38f),
        activeCard = lerp(scheme.surface, scheme.surfaceVariant, if (isDark) 0.34f else 0.14f),
        idleCard = lerp(scheme.surface, scheme.background, if (isDark) 0.36f else 0.08f),
        topHighlight = if (isDark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.65f),
    )

val LocalRpSurfaces = staticCompositionLocalOf<RpSurfaceTokens?> { null }

val ColorScheme.rpSurfaces: RpSurfaceTokens
    @Composable
    @ReadOnlyComposable
    get() = LocalRpSurfaces.current ?: computeRpSurfaceTokens(this)

/** Tokens de resplandor / glow derivados del colorScheme. */
data class RpGlowTokens(
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val surface: Color,
)

val ColorScheme.rpGlows: RpGlowTokens
    @Composable
    @ReadOnlyComposable
    get() =
        RpGlowTokens(
            primary = primary.copy(alpha = 0.35f),
            secondary = secondary.copy(alpha = 0.28f),
            tertiary = tertiary.copy(alpha = 0.25f),
            surface = surfaceVariant.copy(alpha = 0.20f),
        )

/** Gradientes sutiles derivados del tema actual. */
data class RpGradientTokens(
    val surfaceCard: Brush,
    val primaryAccent: Brush,
    val subtleSurface: Brush,
    val shimmer: Brush,
    val workingPulse: Brush,
)

/** Tokens de skeleton de alto contraste derivados del ColorScheme para temas claros y oscuros. */
data class RpSkeletonTokens(
    val base: Color,
    val highlight: Color,
)

val ColorScheme.rpSkeleton: RpSkeletonTokens
    @Composable
    @ReadOnlyComposable
    get() =
        RpSkeletonTokens(
            base = lerp(surfaceVariant, onSurface, 0.14f),
            highlight = lerp(surfaceVariant, onSurface, 0.28f),
        )

val ColorScheme.rpGradients: RpGradientTokens
    @Composable
    @ReadOnlyComposable
    get() =
        RpGradientTokens(
            surfaceCard =
                Brush.verticalGradient(
                    listOf(
                        surface,
                        surfaceVariant.copy(alpha = 0.45f),
                    ),
                ),
            primaryAccent =
                Brush.horizontalGradient(
                    listOf(
                        primary,
                        secondary,
                    ),
                ),
            subtleSurface =
                Brush.verticalGradient(
                    listOf(
                        surface.copy(alpha = 0.95f),
                        background.copy(alpha = 0.85f),
                    ),
                ),
            shimmer =
                Brush.linearGradient(
                    listOf(
                        primary.copy(alpha = 0.12f),
                        secondary.copy(alpha = 0.30f),
                        primary.copy(alpha = 0.12f),
                    ),
                ),
            workingPulse =
                Brush.radialGradient(
                    listOf(
                        primary.copy(alpha = 0.35f),
                        primary.copy(alpha = 0.0f),
                    ),
                ),
        )
