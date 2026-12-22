package app.painter.core.adjust

import app.painter.core.color.Rgba
import app.painter.core.raster.Tile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Public adjustment contracts depend only on graphics primitives and JSON serialization. */
class AdjustmentContractTest {
    @Test
    fun everyKnownTypeRoundTripsDefaultsAndEditedParameters() {
        val edited = listOf(
            BrightnessContrastParams(brightness = 17f, contrast = -23f),
            ExposureParams(exposure = 1.25f, offset = 0.1f, gamma = 0.8f),
            HueSaturationParams(hue = -40f, saturation = 27f, lightness = -11f,
                colorize = true, colorHue = 210f, colorSat = 61f),
            VibranceParams(vibrance = 36f, saturation = -12f),
            TemperatureTintParams(temperature = -31f, tint = 18f),
            ColorBalanceParams(ColorShift(11f, -23f, 35f), ColorShift(-7f, 15f, 29f),
                ColorShift(19f, -21f, -33f), preserveLum = false),
            LevelsParams(rgb = LevelsChannel(10f, 240f, 1.2f, 12f, 231f),
                r = LevelsChannel(gamma = 0.7f), g = LevelsChannel(outBlack = 20f),
                b = LevelsChannel(inWhite = 220f)),
            CurvesParams(rgb = listOf(Pt(0f, 0.1f), Pt(0.4f, 0.6f), Pt(1f, 1f)),
                r = listOf(Pt(0f, 0f), Pt(1f, 0.8f)), a = listOf(Pt(0f, 0f), Pt(1f, 0.5f))),
            GradientMapParams(stops = listOf(GradientMapStop(0.1f, Rgba(0.2f, 0.3f, 0.4f, 0.5f)),
                GradientMapStop(0.9f, Rgba(0.8f, 0.6f, 0.1f, 0.75f))), reverse = true),
            InvertParams(variant = InvertParams.LUMINANCE),
            PosterizeParams(levels = 13),
            ThresholdParams(level = 93f, smooth = 21f),
            BlackWhiteParams(wR = 41f, wG = 52f, wB = 7f, tint = true,
                tintColor = Rgba(0.7f, 0.4f, 0.2f, 0.6f)),
        )
        assertEquals(AdjustKind.ALL.toSet(), edited.map { it.kind }.toSet())
        val defaults = AdjustKind.ALL.map { assertNotNull(AdjustKind.defaults(it)) }
        for (params in defaults + edited) {
            val encoded = AdjustCodec.encode(params)
            val decoded = AdjustCodec.decode(encoded)
            assertEquals(params, decoded, "String round-trip for ${params.kind}")
            assertEquals(params, AdjustCodec.fromJson(AdjustCodec.toJson(params)), "Object round-trip")
            val prepared = AdjustMath.prepare(decoded)
            assertFalse(prepared.isNoOp, params.kind)
            assertEquals(AdjustKind.index(params.kind), prepared.kindIndex)
            assertEquals(AdjustMath.UNIFORMS, prepared.uniforms.size)
            assertTrue(prepared.uniforms.all { it.isFinite() })
        }
    }

    @Test
    fun unknownAndUnreadableKindsPreserveTheirJsonAndRenderAsNoEffect() {
        val objects = listOf(
            """{"kind":"future_adjustment","version":3,"payload":{"curve":[0,0.5,1]},"enabled":true}""",
            """{"kind":"levels","r":{"inBlack":"unreadable"},"future":[1,2,3]}""",
        )
        for (encoded in objects) {
            val raw = Json.parseToJsonElement(encoded).jsonObject
            val decoded = assertIs<UnknownAdjust>(AdjustCodec.fromJson(raw))
            assertEquals(raw, AdjustCodec.toJson(decoded))
            assertEquals(raw, Json.parseToJsonElement(AdjustCodec.encode(decoded)).jsonObject)
            val prepared = AdjustMath.prepare(decoded)
            assertTrue(prepared.isNoOp)
            val original = floatArrayOf(0.1f, 0.2f, 0.3f, 0.5f, 0f, 0f, 0f, 0f)
            val actual = original.copyOf()
            AdjustMath.applyTile(prepared, actual)
            assertArrayEquals(original, actual, 0f)
        }
    }

    @Test
    fun adjustedCopyPreservesSourcePrecisionAlphaAndTransparentPixels() {
        for (precise in listOf(false, true)) {
            val source = Tile(precise)
            source.write(0, 0.125f, 0.25f, 0.375f, 0.5f)
            val before = source.toFloats()
            val adjusted = AdjustMath.adjustedCopy(AdjustMath.prepare(InvertParams()), source)
            assertEquals(precise, adjusted.precise)
            assertArrayEquals(before, source.toFloats(), 0f)
            val actual = adjusted.toFloats()
            assertArrayEquals(floatArrayOf(0.375f, 0.25f, 0.125f, 0.5f), actual.copyOfRange(0, 4), 0.001f)
            assertTrue((4 until actual.size).all { actual[it] == 0f }, "Transparent pixels must remain transparent")
        }
    }

    @Test
    fun alphaCurvesAreAppliedOnlyWhenExplicitlyRequested() {
        val curves = CurvesParams(a = listOf(Pt(0f, 0f), Pt(1f, 0.5f)))
        val prepared = AdjustMath.prepare(AdjustCodec.decode(AdjustCodec.encode(curves)))
        val original = floatArrayOf(0.1f, 0.2f, 0.3f, 0.5f, 0f, 0f, 0f, 0f)
        val keepAlpha = original.copyOf()
        AdjustMath.applyTile(prepared, keepAlpha)
        assertArrayEquals(original, keepAlpha, 0.001f)
        val applyAlpha = original.copyOf()
        AdjustMath.applyTile(prepared, applyAlpha, applyAlpha = true)
        assertArrayEquals(floatArrayOf(0.05f, 0.1f, 0.15f, 0.25f, 0f, 0f, 0f, 0f), applyAlpha, 0.001f)
    }

    @Test
    fun gradientMapMultipliesSourceAndStopAlpha() {
        val color = Rgba(0.3f, 0.6f, 0.9f, 0.5f)
        val params = GradientMapParams(listOf(GradientMapStop(0f, color), GradientMapStop(1f, color)))
        val actual = floatArrayOf(0.1f, 0.2f, 0.3f, 0.5f, 0f, 0f, 0f, 0f)
        AdjustMath.applyTile(AdjustCodec.decode(AdjustCodec.encode(params)), null, actual)
        assertArrayEquals(floatArrayOf(0.075f, 0.15f, 0.225f, 0.25f, 0f, 0f, 0f, 0f), actual, 0.001f)
    }
}
