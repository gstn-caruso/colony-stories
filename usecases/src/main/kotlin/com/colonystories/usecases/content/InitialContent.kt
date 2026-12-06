package com.colonystories.usecases.content

import com.colonystories.simulation.content.ContentCatalog

/** Provee las definiciones con las que empiezan las partidas nuevas. */
fun interface InitialContent {
    fun load(): ContentCatalog
}
