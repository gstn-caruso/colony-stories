package com.colonystories.persistence.h2.content

import com.colonystories.simulation.content.ContentCatalog
import com.colonystories.usecases.content.InitialContent

/** Carga el catálogo SQL distribuido con el juego en una base H2 en memoria. */
object H2InitialContent : InitialContent {
    override fun load(): ContentCatalog = CatalogTables.original(CatalogTables.CONTENT_VERSION)
}
