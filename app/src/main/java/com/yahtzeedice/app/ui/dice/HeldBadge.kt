package com.yahtzeedice.app.ui.dice

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Compact primary-colored HELD badge overlapping the bottom edge of a held die slot. */
@Composable
fun HeldBadge(modifier: Modifier = Modifier) {
  // Keep badge label scaled to the die slot width so it never clips at large system font sizes.
  val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
  val badgeFontSize = (8.5f / fontScale).sp
  val badgeLineHeight = (10f / fontScale).sp
  Surface(
    shape = RoundedCornerShape(99.dp),
    color = MaterialTheme.colorScheme.primary,
    modifier = modifier.height(15.dp),
  ) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
      Text(
        text = "HELD",
        color = MaterialTheme.colorScheme.onPrimary,
        fontSize = badgeFontSize,
        lineHeight = badgeLineHeight,
        fontWeight = FontWeight.Bold,
        letterSpacing = (0.6f / fontScale).sp,
        maxLines = 1,
        softWrap = false,
      )
    }
  }
}
