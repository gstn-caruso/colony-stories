package com.colonystories.desktop.inspection

import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.colonystories.desktop.ui.Theme
import com.colonystories.simulation.colony.Colony.TradeOffer
import com.colonystories.simulation.economy.trade.TradePact
import com.colonystories.simulation.economy.trade.TradePartner
import com.colonystories.simulation.economy.trade.TradePolitics
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.usecases.economy.ReadEconomy
import java.time.format.DateTimeFormatter

/** Presenta la propuesta de trueque y conserva la reserva elegida al reconstruir el inspector. */
internal class TradeInspector(private val ui: Theme) {
    private data class Controls(
        val reserve: Label,
        val less: TextButton,
        val more: TextButton,
        val submit: TextButton,
    )

    private var proposedReserve = DEFAULT_TRADE_RESERVE
    private var controls: Controls? = null
    var partner = TradePartner.VALLE_DEL_SAUCE
        private set

    fun reset(previousVote: TradePolitics.Vote?) {
        proposedReserve = previousVote?.reserve ?: DEFAULT_TRADE_RESERVE
        partner = previousVote?.partner ?: TradePartner.VALLE_DEL_SAUCE
        clearControls()
    }

    fun clearControls() {
        controls = null
    }

    fun addControls(
        side: Table,
        onPartnerChange: () -> Unit,
        onReserveChange: () -> Unit,
        onSubmit: () -> Unit,
        onChronicle: () -> Unit,
    ) {
        val partners = Table()
        for (option in TradePartner.entries) {
            val choice = ui.compactButton(option.label, option == partner) {
                partner = option
                onPartnerChange()
            }
            partners.add(choice).growX().height(32f).pad(2f)
        }
        side.add(partners).growX().padTop(8f).row()

        val proposal = Table()
        val less = ui.compactButton("−", false) { adjustReserve(-1, onReserveChange) }
        val more = ui.compactButton("+", false) { adjustReserve(1, onReserveChange) }
        val reserve = ui.label("", ui.small, Theme.WHITE)
        proposal.add(less).size(28f)
        proposal.add(reserve).expandX()
        proposal.add(more).size(28f)
        side.add(proposal).growX().padTop(8f).row()
        val button = ui.button("Votar el envío", true, onSubmit)
        controls = Controls(reserve, less, more, button)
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
        val terms = offer.partner.terms
        val maxReserve = offer.freeRations - terms.rations
        controls?.let { proposal ->
            proposal.reserve.setText("Reserva mínima · $reserve")
            proposal.less.isDisabled = active || proposedReserve == 0
            proposal.more.isDisabled = active || proposedReserve >= maxReserve
            proposal.submit.apply {
                setText(if (canCancel) "Cancelar trueque" else "Votar el envío")
                isDisabled = !canCancel && (!offer.canVote || proposedReserve > maxReserve)
                color.a = if (isDisabled) .6f else 1f
            }
        }
        val stock = offer.neighborInventory
        val header = "${terms.rations} raciones por ${terms.wood} de madera · ${travelTime(terms.travelTicks)} de viaje" +
            "\nMadera · ${stock.wood} / ${offer.partner.woodCapacity}" +
            "\nRaciones · ${stock.rations} / ${TradePartner.RATION_CAPACITY}" +
            "\nRaciones libres en depósitos conectados · ${offer.freeRations}"
        val needed = (terms.rations + proposedReserve - offer.freeRations).coerceAtLeast(0)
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
                if (snapshot.tick >= arrival) "$shipment pendiente · liberá la casilla del puesto"
                else "$shipment en camino\nLlegada · ${dateAndTime(arrival, snapshot)}"
            }
        }
        return buildList {
            add(header)
            offer.embargo?.let {
                add("Embargo · $EMBARGO_REASON\nReapertura · ${dateAndTime(it.reopensAt, snapshot)}")
                val shortfall = resources.woodShortfall()
                if (shortfall > 0) add("Faltan $shortfall de madera para obras y reparaciones")
            }
            if (!active && offer.risksEmbargo) add("El temor a un embargo puede aumentar la reserva que pide la asamblea")
            if (!active) {
                if (needed > 0) add("Faltan $needed raciones locales para votar esta propuesta")
                if (!stock.hasWoodFor(terms)) add("${offer.partner.label} necesita ${terms.wood} de madera para comerciar")
                if (!stock.hasRoomFor(terms)) add("${offer.partner.label} necesita espacio para recibir ${terms.rations} raciones")
            }
            if (detail != null) add(detail)
        }.joinToString("\n")
    }

    private fun dateAndTime(tick: Long, snapshot: WorldSnapshot): String {
        val date = WorldCalendar.at(tick, snapshot.generationSeed)
        return "${COLONY_DATE.format(date.day.date)} ${date.time}"
    }

    private fun travelTime(ticks: Long): String = when (val days = ticks / WorldCalendar.TICKS_PER_DAY) {
        1L -> "1 día"
        else -> "$days días"
    }

    private companion object {
        const val DEFAULT_TRADE_RESERVE = 3
        val COLONY_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/uuuu")
    }
}
