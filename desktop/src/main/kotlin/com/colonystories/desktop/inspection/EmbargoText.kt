package com.colonystories.desktop.inspection

import com.colonystories.simulation.economy.trade.TradeConflict
import com.colonystories.simulation.economy.trade.TradeConflict.Event
import com.colonystories.simulation.economy.trade.TradeEmbargo
import com.colonystories.simulation.economy.trade.TradeEmbargo.Response
import com.colonystories.simulation.economy.trade.TradeRestriction
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldSnapshot
import java.time.format.DateTimeFormatter

internal const val EMBARGO_REASON = "Valle del Sauce teme perder las raciones que alimentan a sus leñadores."
internal const val EMBARGO_REOPENED = "Valle del Sauce volvió a comerciar."
internal const val EMBARGO_REOPENED_EARLY = "Las raciones llegaron a tiempo y Valle del Sauce reabrió el comercio."
internal const val JUNCO_RAID_RISK = "Si sale otro cargamento a Paso del Junco, el Valle enviará soldados contra el puesto."
internal const val JUNCO_WARNING = "Advertencia de Valle del Sauce. $JUNCO_RAID_RISK"

private val tradeDate = DateTimeFormatter.ofPattern("dd/MM/uuuu")

internal fun WorldSnapshot.tradeDateAndTime(tick: Long): String {
    val date = WorldCalendar.at(tick, generationSeed)
    return "${tradeDate.format(date.day.date)} ${date.time}"
}

internal fun tradeTravelTime(ticks: Long): String = when (val days = ticks / WorldCalendar.TICKS_PER_DAY) {
    1L -> "1 día"
    else -> "$days días"
}

internal fun TradeRestriction.description(snapshot: WorldSnapshot): String {
    val cause = when (reason) {
        TradeRestriction.Reason.VALLEY_EMBARGO ->
            "Embargo de Valle del Sauce por los envíos a Paso del Junco."
        TradeRestriction.Reason.WITHDRAWAL_AGREEMENT ->
            "Despachos al Junco suspendidos por el acuerdo de retirada con Valle del Sauce."
    }
    val remaining = (endsAt - snapshot.tick).coerceAtLeast(0)
    val days = remaining / WorldCalendar.TICKS_PER_DAY
    val minutes = remaining % WorldCalendar.TICKS_PER_DAY * 1440 / WorldCalendar.TICKS_PER_DAY
    val duration = buildList {
        if (days > 0) add(if (days == 1L) "1 día" else "$days días")
        if (minutes >= 60) add("${minutes / 60} h")
        if (minutes % 60 > 0 || isEmpty()) add("${minutes % 60} min")
    }.joinToString(" ")
    return "$cause\nVence el ${snapshot.tradeDateAndTime(endsAt)} · tiempo restante $duration."
}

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

internal fun Event.description(): String = when (kind) {
    Event.Kind.RELIEF_REQUESTED -> "La colonia pidió negociar. Valle del Sauce ofreció 8 de madera por 6 raciones para reabrir el comercio."
    Event.Kind.RELIEF_OFFERED -> "Valle del Sauce ofreció 8 de madera por 6 raciones para reabrir el comercio."
    Event.Kind.PROTEST -> "Valle del Sauce protestó por el despacho a Paso del Junco."
    Event.Kind.WARNING -> JUNCO_WARNING
    Event.Kind.MOBILIZED -> "Valle del Sauce movilizó dos soldados contra el puesto del que salió el envío."
    Event.Kind.TROOPS_ENTERED -> "Dos soldados de Valle del Sauce entraron en el mapa."
    Event.Kind.AGREEMENT -> "La colonia pactó cinco días sin despachos a Paso del Junco. Valle del Sauce ordenó la retirada."
    Event.Kind.POST_DISABLED -> "La incursión dejó el puesto comercial fuera de servicio."
    Event.Kind.POST_REMOVED -> "Valle del Sauce se retiró tras el desmontaje del puesto."
    Event.Kind.TROOPS_WITHDREW -> "Los soldados de Valle del Sauce se retiraron al cabo de dos días."
    Event.Kind.ACCESS_BLOCKED -> "Los soldados del Valle se retiraron tras encontrar el acceso bloqueado."
    Event.Kind.MILITARY_VICTORY -> "La guarnición obligó a los atacantes del Valle a retirarse."
    Event.Kind.DISPATCH_DURING_RAID -> "La colonia despachó otro cargamento a Paso del Junco durante la incursión."
}

internal fun TradeConflict.precedentsDescription(): String? = when (juncoDispatches) {
    0L -> null
    1L -> "Antecedentes con el Valle · 1 despacho al Junco"
    else -> "Antecedentes con el Valle · $juncoDispatches despachos al Junco"
}

internal fun TradeConflict.nextDispatchRisk(): String = when (nextJuncoDispatchTension) {
    TradeConflict.Tension.PROTEST -> "Próximo despacho al Junco · protesta del Valle."
    TradeConflict.Tension.WARNING -> "Próximo despacho al Junco · advertencia del Valle."
    TradeConflict.Tension.MOBILIZED -> if (raid == null)
        "Próximo despacho al Junco · nueva incursión, $nextDispatchDamagePercent % de daño por golpe."
    else "Próximo despacho al Junco · la incursión seguirá con $nextDispatchDamagePercent % de daño por golpe."
    TradeConflict.Tension.CALM -> error("El despacho debe tener una consecuencia comercial")
}
