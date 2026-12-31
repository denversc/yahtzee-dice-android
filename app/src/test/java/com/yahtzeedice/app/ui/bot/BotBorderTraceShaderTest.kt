package com.yahtzeedice.app.ui.bot

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import com.yahtzeedice.app.ui.UniformSink
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.Test

class BotBorderTraceShaderTest {

  private class FakeUniformSink : UniformSink {
    val values = linkedMapOf<String, List<Float>>()

    override fun setFloatUniform(name: String, v: Float) {
      values[name] = listOf(v)
    }

    override fun setFloatUniform(name: String, v1: Float, v2: Float) {
      values[name] = listOf(v1, v2)
    }

    override fun setFloatUniform(name: String, v1: Float, v2: Float, v3: Float) {
      values[name] = listOf(v1, v2, v3)
    }
  }

  @Test
  fun updateWritesAllSevenDeclaredAgslUniformsWithMatchingArity() {
    val declaredUniforms = parseDeclaredUniforms(AGSL_BOT_BORDER_TRACE_SHADER_SRC)
    declaredUniforms.size shouldBe 7

    val sink = FakeUniformSink()
    val controller = BotBorderTraceShaderController(sink)

    controller.update(
      widthPx = 640f,
      heightPx = 112f,
      cornerRadiusPx = 28f,
      insetPx = 1.5f,
      density = 3.0f,
      progress = 0.375f,
      isDark = true,
      color = Color(red = 0.2f, green = 0.4f, blue = 0.8f),
    )

    // Proves every AGSL uniform is written and zero undeclared uniform names are ever written.
    sink.values.keys shouldBe declaredUniforms.keys
    for ((name, expectedArity) in declaredUniforms) {
      sink.values[name]?.size shouldBe expectedArity
    }

    sink.values["uSize"] shouldBe listOf(640f, 112f)
    sink.values["uCornerRadius"] shouldBe listOf(28f)
    sink.values["uInset"] shouldBe listOf(1.5f)
    sink.values["uDensity"] shouldBe listOf(3.0f)
    sink.values["uProgress"] shouldBe listOf(0.375f)
    sink.values["uDarkMode"] shouldBe listOf(1f)
    sink.values["uColor"] shouldBe listOf(0.2f, 0.4f, 0.8f)
  }

  @Test
  fun updateClampsBoundsWrapsProgressAndHandlesLightAndDarkModes() {
    val sink = FakeUniformSink()
    val controller = BotBorderTraceShaderController(sink)

    controller.update(
      widthPx = -10f,
      heightPx = 0f,
      cornerRadiusPx = -4f,
      insetPx = -2f,
      density = 0.1f,
      progress = -0.25f,
      isDark = false,
      color =
        Color(
          red = -0.2f,
          green = 0.5f,
          blue = 1.8f,
          alpha = 1f,
          colorSpace = ColorSpaces.ExtendedSrgb,
        ),
    )

    sink.values["uSize"] shouldBe listOf(1f, 1f)
    sink.values["uCornerRadius"] shouldBe listOf(0f)
    sink.values["uInset"] shouldBe listOf(0f)
    sink.values["uDensity"] shouldBe listOf(0.5f)
    sink.values["uProgress"] shouldBe listOf(0.75f)
    sink.values["uDarkMode"] shouldBe listOf(0f)
    sink.values["uColor"] shouldBe listOf(0f, 0.5f, 1f)

    controller.update(
      widthPx = 200f,
      heightPx = 48f,
      cornerRadiusPx = 12f,
      insetPx = 1f,
      density = 2f,
      progress = 1.25f,
      isDark = true,
      color = Color.White,
    )
    sink.values["uProgress"] shouldBe listOf(0.25f)
    sink.values["uDarkMode"] shouldBe listOf(1f)
  }

  @Test
  fun agslSourceInterpolatesKotlinConstantsAndBleedCoversMaxBloom() {
    AGSL_BOT_BORDER_TRACE_SHADER_SRC shouldContain "const float HEAD_SPAN = $RIBBON_HEAD_SPAN;"
    AGSL_BOT_BORDER_TRACE_SHADER_SRC shouldContain "const float TAIL_SPAN = $RIBBON_TAIL_SPAN;"
    AGSL_BOT_BORDER_TRACE_SHADER_SRC shouldContain "const float RIBBON_EXPONENT = $RIBBON_EXPONENT;"
    AGSL_BOT_BORDER_TRACE_SHADER_SRC shouldContain "const float MAX_BLOOM_DP = $MAX_BLOOM_DP;"
    AGSL_BOT_BORDER_TRACE_SHADER_SRC shouldContain "const float RIBBON_CUTOFF = $RIBBON_CUTOFF;"
    BORDER_TRACE_BLEED_DP.value shouldBeGreaterThanOrEqual MAX_BLOOM_DP
  }

  @Test
  fun borderTraceRibbonEnvelopeFadesSmoothlyAcrossHeadAndTail() {
    borderTraceRibbonEnvelope(0f) shouldBe 1f
    borderTraceRibbonEnvelope(RIBBON_HEAD_SPAN) shouldBe 0f
    borderTraceRibbonEnvelope(-RIBBON_TAIL_SPAN) shouldBe 0f
    borderTraceRibbonEnvelope(0.4f) shouldBe 0f
    borderTraceRibbonEnvelope(-0.4f) shouldBe 0f
    // Near-boundary values below the AGSL cutoff clamp cleanly to exact 0f.
    borderTraceRibbonEnvelope(RIBBON_HEAD_SPAN * 0.99f) shouldBe 0f
    borderTraceRibbonEnvelope(-RIBBON_TAIL_SPAN * 0.99f) shouldBe 0f
    (borderTraceRibbonEnvelope(-0.14f) > borderTraceRibbonEnvelope(-0.24f)).shouldBeTrue()
    (borderTraceRibbonEnvelope(0.05f) > borderTraceRibbonEnvelope(0.11f)).shouldBeTrue()
    // Tail fades more gently than the leading edge at equal absolute distance from peak.
    (borderTraceRibbonEnvelope(-0.10f) > borderTraceRibbonEnvelope(0.10f)).shouldBeTrue()
  }

  private fun parseDeclaredUniforms(agslSource: String): Map<String, Int> {
    val pattern =
      Regex("""^\s*uniform\s+(\S+)\s+([A-Za-z_][A-Za-z0-9_]*)\s*;""", RegexOption.MULTILINE)
    val result = linkedMapOf<String, Int>()
    for (match in pattern.findAll(agslSource)) {
      val type = match.groupValues[1]
      val name = match.groupValues[2]
      result[name] =
        when (type) {
          "float" -> 1
          "float2" -> 2
          "float3" -> 3
          else -> error("Unexpected uniform type: $type")
        }
    }
    return result
  }
}
