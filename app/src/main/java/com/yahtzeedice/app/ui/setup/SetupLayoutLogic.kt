package com.yahtzeedice.app.ui.setup

internal fun shouldStackSetupControls(maxWidthDp: Float, fontScale: Float): Boolean =
  maxWidthDp < 300f || fontScale >= 1.35f
