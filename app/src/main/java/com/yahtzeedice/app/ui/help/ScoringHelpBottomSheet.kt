package com.yahtzeedice.app.ui.help

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import com.yahtzeedice.app.engine.ScoringHelpCatalog
import com.yahtzeedice.app.engine.ScoringHelpTarget
import com.yahtzeedice.app.ui.applyHideStatusBar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScoringHelpBottomSheet(
  target: ScoringHelpTarget,
  fullScreenEnabled: Boolean,
  onDismiss: () -> Unit,
) {
  val spec = ScoringHelpCatalog.specFor(target) ?: return
  val sheetState =
    rememberBottomSheetState(
      initialValue = SheetValue.Hidden,
      enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    contentWindowInsets = { WindowInsets.navigationBars },
  ) {
    // Keep status bar hidden on the sheet window when Hide Status Bar mode is active.
    if (fullScreenEnabled) {
      val sheetView = LocalView.current
      SideEffect {
        val window = (sheetView.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        window.applyHideStatusBar(enabled = true)
      }
    }
    Column(
      modifier =
        Modifier.fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      HelpEntryRow(spec = spec, showLargeHeader = true)
    }
  }
}
