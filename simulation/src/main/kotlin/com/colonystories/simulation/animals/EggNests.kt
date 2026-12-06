package com.colonystories.simulation.animals

import com.colonystories.simulation.map.Cell

/** Permite a la bandada elegir un nido y confirmar la puesta al alcanzarlo. */
internal interface EggNests {
    fun nestHasSpace(cell: Cell): Boolean

    fun depositEgg(cell: Cell): Boolean
}
