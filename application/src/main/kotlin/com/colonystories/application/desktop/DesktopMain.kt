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
import com.colonystories.usecases.playback.Playback
import kotlin.io.path.Path

fun main(args: Array<String>) {
    launchDesktop(Path(args.firstOrNull() ?: "saves"), desktopUseCases())
}

internal fun desktopUseCases(): UseCases = UseCases().also { useCases ->
    Colonies.register(useCases, H2SaveRepository(), H2InitialContent)
    Blueprints.register(useCases)
    Designations.register(useCases)
    ReadEconomy.register(useCases)
    Trade.register(useCases)
    Inspection.register(useCases)
    Colonists.register(useCases)
    Playback.register(useCases)
}
