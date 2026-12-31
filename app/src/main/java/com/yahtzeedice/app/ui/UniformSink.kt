package com.yahtzeedice.app.ui

import android.graphics.RuntimeShader

/** Minimal float-uniform write surface decoupling AGSL shader controllers from [RuntimeShader]. */
internal interface UniformSink {
  fun setFloatUniform(name: String, v: Float)

  fun setFloatUniform(name: String, v1: Float, v2: Float)

  fun setFloatUniform(name: String, v1: Float, v2: Float, v3: Float)
}

internal class RuntimeShaderUniformSink(private val shader: RuntimeShader) : UniformSink {
  override fun setFloatUniform(name: String, v: Float) {
    shader.setFloatUniform(name, v)
  }

  override fun setFloatUniform(name: String, v1: Float, v2: Float) {
    shader.setFloatUniform(name, v1, v2)
  }

  override fun setFloatUniform(name: String, v1: Float, v2: Float, v3: Float) {
    shader.setFloatUniform(name, v1, v2, v3)
  }
}
