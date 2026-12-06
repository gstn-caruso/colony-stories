package com.colonystories.desktop.inspection

import com.colonystories.simulation.economy.trade.TradeEmbargo
import com.colonystories.simulation.economy.trade.TradeEmbargo.Response
import com.colonystories.simulation.world.WorldCalendar

internal const val EMBARGO_REASON = "Valle del Sauce teme perder las raciones que alimentan a sus leñadores."
internal const val EMBARGO_REOPENED = "Valle del Sauce volvió a comerciar."

internal fun TradeEmbargo.startDescription(): String {
    val days = (reopensAt - startedAt) / WorldCalendar.TICKS_PER_DAY
    return "Valle del Sauce suspendió el trueque durante $days días."
}

internal fun TradeEmbargo.Outcome.description(): String = when (response) {
    Response.LOCAL_CONSTRUCTION ->
        "La colonia terminó una obra con madera local durante el embargo · ${checkNotNull(building).label}."
    Response.JUNCO_DELIVERY -> "La colonia recibió madera de Paso del Junco durante el embargo."
    Response.WAITED -> "La colonia esperó la reapertura de Valle del Sauce."
}
