package com.colonystories.desktop.inspection

import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.Cell as TableCell
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.colonystories.desktop.ui.Theme
import com.colonystories.simulation.colony.Colony.TradeOffer
import com.colonystories.simulation.economy.trade.TradeConflict.Tension
import com.colonystories.simulation.economy.trade.TradeConflict
import com.colonystories.simulation.economy.trade.TradeLoad
import com.colonystories.simulation.economy.trade.TradePact
import com.colonystories.simulation.economy.trade.TradePartner
import com.colonystories.simulation.economy.trade.TradePartner.PASO_DEL_JUNCO
import com.colonystories.simulation.economy.trade.TradePolitics
import com.colonystories.simulation.economy.trade.TradeRoute
import com.colonystories.simulation.economy.trade.TradeVoteBlocker
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.usecases.economy.ReadEconomy

/** Presenta la propuesta de trueque y conserva la reserva elegida al reconstruir el inspector. */
internal class TradeInspector(private val ui: Theme) {
    private data class Controls(
        val reserve: Label,
        val less: TextButton,
        val more: TextButton,
        val submit: TextButton,
        val diplomacy: Table,
        val negotiate: TextButton,
        val suspendJunco: TextButton,
        val warning: Label,
        val loads: Table,
        val small: TextButton,
        val standard: TextButton,
        val large: TextButton,
        val reason: Label,
        val reasonRow: TableCell<Label>,
    )

    private data class LoadChoices(val visible: Boolean, val largeUnlocked: Boolean)

    private var proposedReserve = DEFAULT_TRADE_RESERVE
    private var controls: Controls? = null
    private var diplomacyRows: List<Boolean>? = null
    private var loadChoices: LoadChoices? = null
    private var selectedPostId: Long? = null
    var load = TradeLoad.STANDARD
        private set

    fun reset(previousVote: TradePolitics.Vote?) {
        proposedReserve = previousVote?.reserve ?: DEFAULT_TRADE_RESERVE
        selectedPostId = null
        load = TradeLoad.STANDARD
        clearControls()
    }

    fun clearControls() {
        controls = null
        diplomacyRows = null
        loadChoices = null
    }

    fun addControls(
        side: Table,
        postId: Long,
        onReserveChange: () -> Unit,
        onSubmit: () -> Unit,
        onNegotiate: () -> Unit,
        onSuspendJunco: () -> Unit,
        onChronicle: () -> Unit,
    ) {
        if (selectedPostId != postId) {
            selectedPostId = postId
            load = TradeLoad.STANDARD
        }

        val loads = Table()
        val small = ui.compactOption("Reducido") {
            load = TradeLoad.SMALL
            onReserveChange()
        }
        val standard = ui.compactOption("Normal") {
            load = TradeLoad.STANDARD
            onReserveChange()
        }
        val large = ui.compactOption("Ampliado") {
            load = TradeLoad.LARGE
            onReserveChange()
        }
        side.add(loads).growX().row()

        val proposal = Table()
        val less = ui.compactButton("−", false) { adjustReserve(-1, onReserveChange) }
        val more = ui.compactButton("+", false) { adjustReserve(1, onReserveChange) }
        val reserve = ui.label("", ui.small, Theme.WHITE)
        proposal.add(less).size(28f)
        proposal.add(reserve).expandX()
        proposal.add(more).size(28f)
        side.add(proposal).growX().padTop(8f).row()
        val button = ui.button("Votar el envío", true, onSubmit)
        val diplomacy = Table()
        val negotiate = ui.compactButton("Negociar la reapertura", false, onNegotiate)
        val suspendJunco = ui.compactButton("Pactar 5 días sin envíos al Junco", false, onSuspendJunco)
        val warning = ui.label(JUNCO_RAID_RISK, ui.small, Theme.GOLD).apply { setWrap(true) }
        side.add(diplomacy).growX().row()
        val reason = ui.label("", ui.small, Theme.GOLD).apply { setWrap(true) }
        val reasonRow = side.add<Label>(null).growX()
        reasonRow.row()
        controls = Controls(
            reserve, less, more, button, diplomacy, negotiate, suspendJunco, warning,
            loads, small, standard, large, reason, reasonRow,
        )
        side.add<TextButton?>(button).height(36f).padTop(8f).row()
        side.add(ui.compactButton("Ver crónica de la asamblea", false, onChronicle)).height(32f).padTop(6f).row()
    }

    private fun adjustReserve(change: Int, onChange: () -> Unit) {
        proposedReserve = (proposedReserve + change).coerceAtLeast(0)
        onChange()
    }

    fun submit(pact: TradePact?, postId: Long, cancel: () -> Boolean, vote: (Int) -> TradePolitics.Vote?): String? {
        if (pact?.postId == postId && pact.arrivalTick == null) {
            return if (cancel()) "Trueque cancelado." else null
        }
        val result = vote(proposedReserve) ?: return null
        val decision = if (result.approved) "aprobó" else "rechazó"
        return "La asamblea $decision el envío a ${result.partner.label} · " +
            "${result.support} de ${result.ballots.size} a favor."
    }

    fun describe(offer: TradeOffer, snapshot: WorldSnapshot, postId: Long, resources: ReadEconomy.View): String {
        val pact = offer.pact
        val canCancel = pact?.postId == postId && pact.arrivalTick == null
        val active = pact?.received == false
        val reserve = if (active && pact.postId == postId) pact.reserve else proposedReserve
        val terms = offer.terms
        val maxReserve = offer.freeRations - terms.rations
        val needed = (terms.rations.toLong() + proposedReserve - offer.freeRations).coerceAtLeast(0)
        controls?.let { proposal ->
            proposal.reserve.setText("Reserva mínima · $reserve")
            proposal.less.isDisabled = active || proposedReserve == 0
            proposal.more.isDisabled = active || proposedReserve >= maxReserve
            proposal.submit.apply {
                setText(when {
                    canCancel -> "Cancelar trueque"
                    offer.embargoRelief -> "Votar la reapertura"
                    offer.blocker == TradeVoteBlocker.RESTRICTION -> "Envíos suspendidos"
                    else -> "Votar el envío"
                })
                isDisabled = !canCancel && (!offer.canVote || proposedReserve > maxReserve)
                color.a = if (isDisabled) .6f else 1f
            }
            updateDiplomacy(proposal, offer)
            updateLoadChoices(proposal, LoadChoices(!offer.embargoRelief, offer.largeCargoUnlocked), active)
            val reason = when {
                canCancel -> null
                offer.blocker != null -> blockingReason(offer, postId)
                needed > 0 -> "Faltan $needed raciones en depósitos conectados para respetar la reserva. Podés bajar la reserva."
                else -> null
            }
            updateReason(proposal, reason)
        }
        val stock = offer.neighborInventory
        val route = checkNotNull(snapshot.colony).tradeRelations.routes.getValue(postId)
        val header = "${route.partner.label} · Ruta del puesto\n" +
            "${terms.rations} raciones por ${terms.wood} de madera · ${tradeTravelTime(terms.travelTicks)} de viaje" +
            "\nMadera · ${stock.wood} / ${offer.partner.woodCapacity}" +
            "\nRaciones · ${stock.rations} / ${TradePartner.RATION_CAPACITY}" +
            "\nRaciones libres en depósitos conectados · ${offer.freeRations}"
        val detail = when {
            pact == null || (pact.postId != postId && pact.received) -> null
            pact.postId != postId -> "Hay un envío a ${pact.partner.label} en otro puesto"
            pact.received -> "Último envío a ${pact.partner.label} · madera recibida"
            pact.arrivalTick == null -> {
                val loaded = "Envío a ${pact.partner.label} · ${pact.stagedRations} / ${pact.terms.rations} raciones cargadas"
                if (pact.stagedRations + offer.freeRations < pact.terms.rations + pact.reserve)
                    "$loaded\nEn espera de raciones para respetar la reserva"
                else loaded
            }
            else -> {
                val arrival = checkNotNull(pact.arrivalTick)
                val shipment = "Madera de ${pact.partner.label}"
                if (snapshot.tick >= arrival && offer.postDisabled) "$shipment pendiente · espera la reparación del puesto"
                else if (snapshot.tick >= arrival) "$shipment pendiente · liberá la casilla del puesto"
                else "$shipment en camino\nLlegada · ${snapshot.tradeDateAndTime(arrival)}"
            }
        }
        return buildList {
            add(header)
            offer.postCondition?.let { add("Estado del puesto · ${it / 100} %") }
            if (offer.garrisonAssigned) add("Defensores en posición · ${offer.defendersInPosition}")
            if (offer.partner == TradePartner.PASO_DEL_JUNCO && (offer.embargo != null || offer.risksEmbargo)) {
                add(offer.conflict.nextDispatchRisk())
            }
            offer.restriction?.let { add(it.description(snapshot)) }
            if (!route.readyForLargeShipments) {
                add("Entregas completadas · ${route.completedShipments} / ${TradeRoute.DELIVERIES_FOR_LARGE_SHIPMENTS} para ampliar")
            }
            if (offer.embargo != null && offer.partner == TradePartner.VALLE_DEL_SAUCE) {
                val shortfall = resources.woodShortfall()
                if (shortfall > 0) add("Faltan $shortfall de madera para obras y reparaciones")
            }
            if (offer.embargoRelief) add("Oferta excepcional. Las raciones deben llegar antes de la reapertura prevista.")
            val conflict = offer.conflict
            val raid = conflict.raid
            conflict.precedentsDescription()?.let(::add)
            when (conflict.tension) {
                Tension.CALM -> Unit
                Tension.PROTEST -> add("Valle del Sauce protestó por los despachos a Paso del Junco.")
                Tension.WARNING -> Unit
                Tension.MOBILIZED -> if (raid?.postId == postId) {
                    val attackers = raid.soldiers.count { it.attacking }
                    add(when {
                        raid.enteredAt == null -> "Soldados movilizados · entrada a partir del ${snapshot.tradeDateAndTime(raid.entersAt)}."
                        attackers > 0 -> "$attackers de ${raid.soldiers.size} soldados atacan el puesto."
                        raid.blocked -> "Los soldados no encuentran paso hacia el puesto."
                        else -> "Dos soldados buscan acceso al puesto."
                    })
                    add("Daño al acercarse · ${TradeConflict.PROXIMITY_DAMAGE_PERCENT} % por edificio")
                    add("Daño por golpe · ${conflict.strikeDamagePercent} % del estado máximo")
                } else add("Valle del Sauce movilizó soldados contra otro puesto comercial.")
            }
            if (!active && offer.risksEmbargo) add("El temor a un embargo puede aumentar la reserva que pide la asamblea")
            if (detail != null) add(detail)
        }.joinToString("\n")
    }

    private fun blockingReason(offer: TradeOffer, postId: Long): String? = when (checkNotNull(offer.blocker)) {
        TradeVoteBlocker.RESTRICTION -> null
        TradeVoteBlocker.POST_UNAVAILABLE -> "Hace falta un puesto comercial terminado."
        TradeVoteBlocker.POST_DISMANTLING -> "Cancelá el desmontaje si querés volver a usar este puesto."
        TradeVoteBlocker.POST_DAMAGED -> "El puesto está fuera de servicio hasta que se complete la reparación."
        TradeVoteBlocker.POST_UNREACHABLE -> "Los colonos necesitan acceso al puesto para cargar el envío."
        TradeVoteBlocker.DIFFERENT_PARTNER -> "Este puesto está dedicado a otro socio."
        TradeVoteBlocker.ACTIVE_SHIPMENT -> {
            val pact = checkNotNull(offer.pact)
            if (pact.postId == postId) "Ya hay un envío en curso en este puesto."
            else "Primero tiene que terminar el envío a ${pact.partner.label} del otro puesto."
        }
        TradeVoteBlocker.LOAD_LOCKED -> "La ruta todavía necesita completar las entregas que habilitan el envío ampliado."
        TradeVoteBlocker.WOOD_STACK_LIMIT -> "La pila de descarga admite menos de ${offer.terms.wood} de madera."
        TradeVoteBlocker.NEIGHBOR_WOOD ->
            "${offer.partner.label} tiene ${offer.neighborInventory.wood} de madera y este envío requiere ${offer.terms.wood}."
        TradeVoteBlocker.NEIGHBOR_RATION_SPACE ->
            "${offer.partner.label} necesita espacio para recibir ${offer.terms.rations} raciones."
        TradeVoteBlocker.DEPOT_RATIONS ->
            "Hay ${offer.freeRations} raciones en depósitos conectados y el envío requiere ${offer.terms.rations} antes de contar la reserva."
    }

    private fun updateReason(proposal: Controls, reason: String?) {
        if (reason == null) {
            if (proposal.reasonRow.actor != null) proposal.reasonRow.setActor(null).padTop(0f)
        } else {
            proposal.reason.setText(reason)
            if (proposal.reasonRow.actor == null) proposal.reasonRow.setActor(proposal.reason).padTop(7f)
        }
    }

    private fun updateLoadChoices(proposal: Controls, choices: LoadChoices, active: Boolean) {
        if (choices != loadChoices) {
            loadChoices = choices
            proposal.loads.clear()
            if (choices.visible) {
                proposal.loads.add(proposal.small).growX().height(32f).pad(6f, 0f, 0f, 3f)
                proposal.loads.add(proposal.standard).growX().height(32f).pad(6f, 0f, 0f, 3f)
                if (choices.largeUnlocked) proposal.loads.add(proposal.large).growX().height(32f).padTop(6f)
            }
        }
        if (!choices.visible) return
        proposal.small.isChecked = load == TradeLoad.SMALL
        proposal.standard.isChecked = load == TradeLoad.STANDARD
        proposal.large.isChecked = load == TradeLoad.LARGE
        proposal.small.isDisabled = active
        proposal.standard.isDisabled = active
        proposal.large.isDisabled = active
    }

    private fun updateDiplomacy(proposal: Controls, offer: TradeOffer) {
        val canRequest = offer.canNegotiate
        val canSuspend = offer.canSuspendJunco
        val conflict = offer.conflict
        val warn = conflict.raid == null && (conflict.tension == Tension.WARNING ||
            (offer.partner == PASO_DEL_JUNCO && conflict.nextJuncoDispatchTension == Tension.MOBILIZED))
        val rows = listOf(canRequest, canSuspend, warn)
        if (rows == diplomacyRows) return
        diplomacyRows = rows
        proposal.diplomacy.clear()
        if (canRequest) proposal.diplomacy.add(proposal.negotiate).height(32f).padTop(6f).row()
        if (canSuspend) proposal.diplomacy.add(proposal.suspendJunco).height(32f).padTop(6f).row()
        if (warn) proposal.diplomacy.add(proposal.warning).growX().padTop(6f).row()
    }

    private companion object {
        const val DEFAULT_TRADE_RESERVE = 3
    }
}
