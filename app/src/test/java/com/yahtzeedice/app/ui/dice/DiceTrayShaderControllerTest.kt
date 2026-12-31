package com.yahtzeedice.app.ui.dice

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import com.yahtzeedice.app.ui.UniformSink
import io.kotest.matchers.shouldBe
import org.junit.Test

class DiceTrayShaderControllerTest {

  private class FakeUniformSink : UniformSink {
    val values = linkedMapOf<String, List<Float>>()
    var writeCount = 0

    override fun setFloatUniform(name: String, v: Float) {
      values[name] = listOf(v)
      writeCount++
    }

    override fun setFloatUniform(name: String, v1: Float, v2: Float) {
      values[name] = listOf(v1, v2)
      writeCount++
    }

    override fun setFloatUniform(name: String, v1: Float, v2: Float, v3: Float) {
      values[name] = listOf(v1, v2, v3)
      writeCount++
    }
  }

  @Test
  fun configuringTrayAndAllFiveDiceWritesEveryDeclaredUniformWithMatchingArity() {
    val declaredUniforms = parseDeclaredUniforms(AGSL_DICE_SHADER_SRC)
    val sink = FakeUniformSink()
    val controller = DiceTrayShaderController(sink)

    controller.setDieHalfPx(48f)
    controller.setCameraZ(9.2f)
    controller.applyTheme(
      isDark = false,
      onSurface = Color(red = 0.2f, green = 0.3f, blue = 0.4f),
    )
    for (i in 0 until DiceTrayShaderController.MAX_DICE) {
      controller.updateDie(
        index = i,
        slotX = 50f + i * 100f,
        slotY = 80f,
        pose = DiePose(rotation = Quat.targetForFace(i + 1)),
      )
    }

    // Proves every AGSL uniform is written and zero undeclared uniform names are ever written.
    sink.values.keys shouldBe declaredUniforms.keys
    for ((name, expectedArity) in declaredUniforms) {
      sink.values[name]?.size shouldBe expectedArity
    }
  }

  @Test
  fun initWritesExpectedDefaultsAndHidesAllDice() {
    val sink = FakeUniformSink()
    DiceTrayShaderController(sink)

    sink.values["uCamZ"] shouldBe listOf(9.0f)
    sink.values["uDieHalfPx"] shouldBe listOf(60f)
    sink.values["uDarkMode"] shouldBe listOf(0f)
    sink.values["uShadowColor"] shouldBe listOf(0.08f, 0.10f, 0.14f)
    for (i in 0 until DiceTrayShaderController.MAX_DICE) {
      sink.values["uVisible$i"] shouldBe listOf(0f)
    }
  }

  @Test
  fun clampsDieHalfPxCameraZAndShadowColor() {
    val sink = FakeUniformSink()
    val controller = DiceTrayShaderController(sink)

    controller.setDieHalfPx(-5f)
    sink.values["uDieHalfPx"] shouldBe listOf(1f)
    controller.setDieHalfPx(0f)
    sink.values["uDieHalfPx"] shouldBe listOf(1f)
    controller.setDieHalfPx(42.5f)
    sink.values["uDieHalfPx"] shouldBe listOf(42.5f)

    controller.setCameraZ(1.5f)
    sink.values["uCamZ"] shouldBe listOf(4f)
    controller.setCameraZ(-2f)
    sink.values["uCamZ"] shouldBe listOf(4f)
    controller.setCameraZ(9.2f)
    sink.values["uCamZ"] shouldBe listOf(9.2f)
  }

  @Test
  fun applyThemeWritesDarkAndLightModeUniforms() {
    val sink = FakeUniformSink()
    val controller = DiceTrayShaderController(sink)

    controller.applyTheme(
      isDark = true,
      onSurface = Color(red = 0.9f, green = 0.8f, blue = 0.7f),
    )
    sink.values["uDarkMode"] shouldBe listOf(1f)
    sink.values["uShadowColor"] shouldBe listOf(0.02f, 0.03f, 0.05f)

    controller.applyTheme(
      isDark = false,
      onSurface = Color(red = 0.2f, green = 0.4f, blue = 0.8f),
    )
    sink.values["uDarkMode"] shouldBe listOf(0f)
    sink.values["uShadowColor"] shouldBe listOf(0.2f * 0.55f, 0.4f * 0.55f, 0.8f * 0.65f)

    controller.applyTheme(
      isDark = false,
      onSurface =
        Color(
          red = -0.1f,
          green = 0.5f,
          blue = 2.0f,
          alpha = 1f,
          colorSpace = ColorSpaces.ExtendedSrgb,
        ),
    )
    sink.values["uShadowColor"] shouldBe listOf(0f, 0.5f * 0.55f, 1f)
  }

  @Test
  fun setDieHiddenClearsVisibilityAndIgnoresOutOfRangeIndices() {
    val sink = FakeUniformSink()
    val controller = DiceTrayShaderController(sink)

    controller.updateDie(index = 2, slotX = 10f, slotY = 20f, pose = DiePose())
    sink.values["uVisible2"] shouldBe listOf(1f)

    controller.setDieHidden(2)
    sink.values["uVisible2"] shouldBe listOf(0f)

    val writesBefore = sink.writeCount
    val keysBefore = sink.values.keys.toSet()

    controller.setDieHidden(-1)
    controller.setDieHidden(DiceTrayShaderController.MAX_DICE)
    controller.setDieHidden(99)
    controller.updateDie(index = -1, slotX = 1f, slotY = 2f, pose = DiePose())
    controller.updateDie(
      index = DiceTrayShaderController.MAX_DICE,
      slotX = 1f,
      slotY = 2f,
      pose = DiePose(),
    )

    sink.writeCount shouldBe writesBefore
    sink.values.keys shouldBe keysBefore
  }

  @Test
  fun updateDiePacksRowMajorInverseRotationRowsAndPose() {
    val sink = FakeUniformSink()
    val controller = DiceTrayShaderController(sink)
    val rotation = Quat.fromAxisAngle(1f, 2f, -3f, 1.15f)
    val expectedRows = FloatArray(9)
    rotation.writeInverseRowsInto(expectedRows, 0)

    controller.updateDie(
      index = 3,
      slotX = 123.5f,
      slotY = 45.25f,
      pose =
        DiePose(
          offsetXNorm = 0.15f,
          offsetYNorm = -0.25f,
          heightNorm = 0.8f,
          rotation = rotation,
        ),
    )

    sink.values["uVisible3"] shouldBe listOf(1f)
    sink.values["uSlot3"] shouldBe listOf(123.5f, 45.25f)
    sink.values["uPos3"] shouldBe listOf(0.15f, -0.25f, 0.8f)
    sink.values["uR3a"] shouldBe listOf(expectedRows[0], expectedRows[1], expectedRows[2])
    sink.values["uR3b"] shouldBe listOf(expectedRows[3], expectedRows[4], expectedRows[5])
    sink.values["uR3c"] shouldBe listOf(expectedRows[6], expectedRows[7], expectedRows[8])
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
