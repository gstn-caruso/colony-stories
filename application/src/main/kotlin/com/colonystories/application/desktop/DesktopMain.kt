package com.colonystories.application.desktop

import com.colonystories.desktop.game.launchDesktop
import com.colonystories.persistence.h2.H2SaveRepository
import com.colonystories.persistence.h2.content.H2InitialContent
import com.colonystories.usecases.UseCases
import com.colonystories.usecases.colonies.Colonies
import com.colonystories.usecases.colonists.Colonists
import com.colonystories.usecases.construction.Blueprints
import com.colonystories.usecases.economy.Designations
import com.colonystories.usecases.economy.ReadEconomy
import com.colonystories.usecases.economy.Trade
import com.colonystories.usecases.inspection.Inspection
import com.colonystories.usecases.saves.AutosaveInterval
import kotlin.io.path.Path

fun main(args: Array<String>) {
    val options = DesktopOptions.parse(args)
    launchDesktop(options.directory, desktopUseCases(), options.autosaveTicks)
}

private data class DesktopOptions(val directory: java.nio.file.Path, val autosaveTicks: Long) {
    companion object {
        fun parse(args: Array<String>): DesktopOptions {
            val prefix = "--autosave-ticks="
            val (intervals, directories) = args.partition { it.startsWith(prefix) }
            require(intervals.size <= 1 && directories.size <= 1 && directories.none { it.startsWith("--") }) {
                "Uso: desktop [carpeta-de-partidas] [--autosave-ticks=N]"
            }
            val interval = intervals.singleOrNull()?.let { option ->
                requireNotNull(option.removePrefix(prefix).toLongOrNull()?.takeIf { it > 0L }) {
                    "--autosave-ticks requiere un entero positivo."
                }
            } ?: AutosaveInterval.DEFAULT_TICKS
            return DesktopOptions(Path(directories.singleOrNull() ?: "saves"), interval)
        }
    }
}

internal fun desktopUseCases(): UseCases = UseCases().also { useCases ->
    Colonies.register(useCases, H2SaveRepository(), H2InitialContent)
    Blueprints.register(useCases)
    Designations.register(useCases)
    ReadEconomy.register(useCases)
    Trade.register(useCases)
    Inspection.register(useCases)
    Colonists.register(useCases)
}
