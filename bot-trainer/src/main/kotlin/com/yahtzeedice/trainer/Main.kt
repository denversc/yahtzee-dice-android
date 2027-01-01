package com.yahtzeedice.trainer

const val COMMAND_TRAIN: String = "train"
const val COMMAND_EVAL: String = "eval"
const val COMMAND_USAGE: String = "usage"

/**
 * Resolves the top-level CLI subcommand from [args].
 *
 * Recognizes `"train"` and `"eval"` (case-insensitive); missing, help, or unrecognized arguments
 * resolve to [COMMAND_USAGE].
 */
fun parseCommand(args: Array<String>): String =
  when (args.firstOrNull()?.trim()?.lowercase()) {
    COMMAND_TRAIN -> COMMAND_TRAIN
    COMMAND_EVAL -> COMMAND_EVAL
    else -> COMMAND_USAGE
  }

/** Returns CLI usage text for the `:bot-trainer` entrypoint. */
fun usageText(): String =
  """
  Usage: bot-trainer <command> [options]

  Commands:
    train    Train Expert bot models and export .ymodel weights
    eval     Evaluate Expert bot models against benchmark suites
  """
    .trimIndent()

fun main(args: Array<String>) {
  when (parseCommand(args)) {
    COMMAND_TRAIN -> println("Expert bot trainer: 'train' pipeline is not yet implemented.")
    COMMAND_EVAL -> println("Expert bot trainer: 'eval' benchmark suite is not yet implemented.")
    else -> println(usageText())
  }
}
