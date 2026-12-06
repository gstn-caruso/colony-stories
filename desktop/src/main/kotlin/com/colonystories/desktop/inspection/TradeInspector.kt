package com.colonystories.desktop.inspection

import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.colonystories.desktop.ui.Theme
import com.colonystories.simulation.economy.trade.TradePact
import com.colonystories.simulation.world.WorldCalendar
import com.colonystories.simulation.world.WorldSnapshot
import com.colonystories.simulation.world.WorldState
import com.colonystories.usecases.UseCases
import com.colonystories.usecases.economy.Trade
import java.time.format.DateTimeFormatter

/** Presenta la propuesta de trueque y conserva la reserva elegida al reconstruir el inspector. */
internal class TradeInspector(private val ui: Theme, private val useCases: UseCases) {
    private data class Controls(
        val reserve: Label,
        val less: TextButton,
        val more: TextButton,
        val submit: TextButton,
    )

    private var proposedReserve = DEFAULT_TRADE_RESERVE
    private var controls: Controls? = null

    fun reset(previousReserve: Int?) {
        proposedReserve = previousReserve ?: DEFAULT_TRADE_RESERVE
        clearControls()
    }

    fun clearControls() {
        controls = null
    }

    fun addControls(
        side: Table,
        onReserveChange: () -> Unit,
        onSubmit: () -> Unit,
        onChronicle: () -> Unit,
    ) {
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

    fun submit(world: WorldState, postId: Long, pact: TradePact?): String? {
        val cancel = pact?.postId == postId && pact.arrivalTick == null
        if (cancel) {
            val cancelled = useCases.execute(Trade.CANCEL, Trade.Request(world, postId))
            return if (cancelled) "Trueque cancelado." else null
        }
        val vote = useCases.execute(Trade.VOTE, Trade.Proposal(world, postId, proposedReserve)) ?: return null
        val result = if (vote.approved) "aprobó" else "rechazó"
        return "La asamblea $result el envío · ${vote.support} de ${vote.ballots.size} a favor."
    }

    fun describe(world: WorldState, snapshot: WorldSnapshot, postId: Long): String {
        val offer = useCases.execute(Trade.OFFER, Trade.Request(world, postId))
        val pact = offer.pact
        val canCancel = pact?.postId == postId && pact.arrivalTick == null
        val active = pact?.received == false
        val reserve = if (active && pact.postId == postId) pact.reserve else proposedReserve
        val maxReserve = offer.freeRations - TradePact.RATIONS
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
        val header = "${TradePact.NEIGHBOR}\n${TradePact.RATIONS} raciones por ${TradePact.WOOD} de madera" +
            "\nRaciones libres en depósitos conectados · ${offer.freeRations}"
        val needed = (TradePact.RATIONS + proposedReserve - offer.freeRations).coerceAtLeast(0)
        val detail = when {
            !active && needed > 0 -> "Faltan $needed raciones para votar esta propuesta"
            pact == null || (pact.postId != postId && pact.received) ->
                "Entrega un día después de la salida"
            pact.postId != postId -> "Hay un trueque en curso en otro puesto"
            pact.received -> "Último envío · madera recibida"
            pact.arrivalTick == null -> {
                val loaded = "Cargadas · ${pact.stagedRations} / ${TradePact.RATIONS}"
                if (pact.stagedRations + offer.freeRations < TradePact.RATIONS + pact.reserve)
                    "$loaded\nEn espera de raciones para respetar la reserva"
                else "$loaded\nEntrega un día después de la salida"
            }
            else -> {
                val arrival = checkNotNull(pact.arrivalTick)
                val date = WorldCalendar.at(arrival, snapshot.generationSeed)
                if (snapshot.tick >= arrival) "Entrega pendiente · liberá la casilla del puesto"
                else "Madera en camino\nLlegada · ${COLONY_DATE.format(date.day.date)} ${date.time}"
            }
        }
        return "$header\n$detail"
    }

    private companion object {
        const val DEFAULT_TRADE_RESERVE = 3
        val COLONY_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/uuuu")
    }
}
