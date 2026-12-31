package com.yahtzeedice.app.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material3.ripple
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputEventHandler
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.node.invalidateSemantics
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role

/**
 * Click/long-click modifier backed by [detectTapGestures] and Material ripple without invoking
 * Android's unconditional `clickable` sound effect, so gameplay click sounds remain strictly gated
 * by `soundSettings`.
 *
 * Uses a persistent [Modifier.Node] so toggling [enabled] never restarts pointer input (preserving
 * in-flight long-press help gestures) and always balances [PressInteraction.Press] with
 * [PressInteraction.Release] or [PressInteraction.Cancel].
 */
internal fun Modifier.soundGatedClickable(
  enabled: Boolean,
  role: Role? = null,
  mergeDescendants: Boolean = false,
  onLongClickLabel: String? = null,
  onClick: () -> Unit,
  onLongClick: (() -> Unit)? = null,
): Modifier =
  this then
    SoundGatedClickableElement(
      enabled = enabled,
      role = role,
      mergeDescendants = mergeDescendants,
      onLongClickLabel = onLongClickLabel,
      onClick = onClick,
      onLongClick = onLongClick,
    )

private data class SoundGatedClickableElement(
  val enabled: Boolean,
  val role: Role?,
  val mergeDescendants: Boolean,
  val onLongClickLabel: String?,
  val onClick: () -> Unit,
  val onLongClick: (() -> Unit)?,
) : ModifierNodeElement<SoundGatedClickableNode>() {
  override fun create(): SoundGatedClickableNode =
    SoundGatedClickableNode(
      enabled = enabled,
      nodeRole = role,
      mergeDescendants = mergeDescendants,
      onLongClickLabel = onLongClickLabel,
      onClickAction = onClick,
      onLongClickAction = onLongClick,
    )

  override fun update(node: SoundGatedClickableNode) {
    node.update(
      enabled = enabled,
      role = role,
      mergeDescendants = mergeDescendants,
      onLongClickLabel = onLongClickLabel,
      onClick = onClick,
      onLongClick = onLongClick,
    )
  }

  override fun InspectorInfo.inspectableProperties() {
    name = "soundGatedClickable"
    properties["enabled"] = enabled
    properties["role"] = role
    properties["mergeDescendants"] = mergeDescendants
    properties["onLongClickLabel"] = onLongClickLabel
    properties["onClick"] = onClick
    properties["onLongClick"] = onLongClick
  }
}

private class SoundGatedClickableNode(
  private var enabled: Boolean,
  private var nodeRole: Role?,
  private var mergeDescendants: Boolean,
  private var onLongClickLabel: String?,
  private var onClickAction: () -> Unit,
  private var onLongClickAction: (() -> Unit)?,
) : DelegatingNode(), SemanticsModifierNode {
  private val interactionSource = MutableInteractionSource()
  private var activePress: PressInteraction.Press? = null
  private var hasLongClick: Boolean = onLongClickAction != null

  init {
    delegate(ripple().create(interactionSource))
  }

  private val pointerInputNode =
    delegate(
      SuspendingPointerInputModifierNode(
        PointerInputEventHandler {
          if (!enabled && !hasLongClick) return@PointerInputEventHandler
          val longPressHandler: ((Offset) -> Unit)? =
            if (hasLongClick) {
              { onLongClickAction?.invoke() }
            } else {
              null
            }
          detectTapGestures(
            onPress = { offset ->
              if (!enabled) return@detectTapGestures
              val press = PressInteraction.Press(offset)
              interactionSource.emit(press)
              activePress = press
              var released = false
              try {
                released = tryAwaitRelease()
              } finally {
                if (activePress === press) {
                  activePress = null
                  interactionSource.tryEmit(
                    if (released) {
                      PressInteraction.Release(press)
                    } else {
                      PressInteraction.Cancel(press)
                    },
                  )
                }
              }
            },
            onTap = { if (enabled) onClickAction() },
            onLongPress = longPressHandler,
          )
        },
      ),
    )

  override val shouldMergeDescendantSemantics: Boolean
    get() = mergeDescendants

  override fun onDetach() {
    disposeActivePress()
  }

  fun update(
    enabled: Boolean,
    role: Role?,
    mergeDescendants: Boolean,
    onLongClickLabel: String?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
  ) {
    val nowHasLongClick = onLongClick != null
    val wasPointerActive = this.enabled || this.hasLongClick
    val nowPointerActive = enabled || nowHasLongClick
    val longClickPresenceChanged = this.hasLongClick != nowHasLongClick
    val semanticsChanged =
      this.enabled != enabled ||
        this.nodeRole != role ||
        this.mergeDescendants != mergeDescendants ||
        this.onLongClickLabel != onLongClickLabel ||
        longClickPresenceChanged

    if (this.enabled && !enabled) {
      disposeActivePress()
    }

    this.enabled = enabled
    this.nodeRole = role
    this.mergeDescendants = mergeDescendants
    this.onLongClickLabel = onLongClickLabel
    this.onClickAction = onClick
    this.onLongClickAction = onLongClick
    this.hasLongClick = nowHasLongClick

    if (longClickPresenceChanged || wasPointerActive != nowPointerActive) {
      pointerInputNode.resetPointerInputHandler()
    }
    if (semanticsChanged) {
      invalidateSemantics()
    }
  }

  private fun disposeActivePress() {
    val press = activePress ?: return
    activePress = null
    interactionSource.tryEmit(PressInteraction.Cancel(press))
  }

  override fun SemanticsPropertyReceiver.applySemantics() {
    nodeRole?.let { role = it }
    if (enabled) {
      onClick {
        onClickAction()
        true
      }
    } else if (onLongClickAction == null) {
      disabled()
    }
    if (onLongClickAction != null) {
      onLongClick(label = onLongClickLabel) {
        onLongClickAction?.invoke()
        true
      }
    }
  }
}
