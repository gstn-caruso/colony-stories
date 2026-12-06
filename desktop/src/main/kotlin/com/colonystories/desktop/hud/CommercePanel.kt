package com.colonystories.desktop.hud

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.scenes.scene2d.ui.Cell as TableCell
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.colonystories.desktop.inspection.JUNCO_WARNING
import com.colonystories.desktop.inspection.description
import com.colonystories.desktop.inspection.precedentsDescription
import com.colonystories.desktop.inspection.nextDispatchRisk
import com.colonystories.desktop.inspection.tradeDateAndTime
import com.colonystories.desktop.inspection.tradeTravelTime
import com.colonystories.desktop.ui.Theme
import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.construction.BuildingType
import com.colonystories.simulation.economy.trade.TradeConflict.Tension
import com.colonystories.simulation.economy.trade.TradeLoad
import com.colonystories.simulation.economy.trade.TradePartner
import com.colonystories.simulation.economy.trade.TradePartner.VALLE_DEL_SAUCE
import com.colonystories.simulation.economy.trade.TradePolitics.Reaction.Kind.JUNCO_CONCERN
import com.colonystories.simulation.economy.trade.TradeRoute
import com.colonystories.simulation.map.Cell
import com.colonystories.simulation.world.WorldSnapshot

internal class CommercePanel(
    private val ui: Theme,
    scrollGutter: Float,
    private val inspectPost: (Long) -> Unit,
) {
    private data class PartnerRow(val status: Label, val inventory: Label)
    private data class Post(val id: Long, val cell: Cell, val status: String, val route: TradeRoute?)

    private val rows = Table().top().padRight(scrollGutter)
    val scroll = ui.verticalScroll(rows)
    private val shipmentTitle = ui.label("", ui.button, Theme.WHITE)
    private val shipmentDetail = wrapped(Theme.SOFT)
    private val shipmentDetailRow: TableCell<Label>
    private val diplomacy = wrapped(Theme.GOLD)
    private val diplomacyRow: TableCell<Label>
    private val partners: Map<TradePartner, PartnerRow>
    private val posts = Table().top()
    private var displayedPosts: List<Post>? = null

    init {
        rows.defaults().growX().left()
        val shipment = card()
        shipment.add(shipmentTitle).growX().left().row()
        shipmentDetailRow = shipment.add<Label>(null).growX()
        shipmentDetailRow.row()
        rows.add(shipment).padBottom(8f).row()
        diplomacyRow = rows.add<Label>(null)
        diplomacyRow.row()

        partners = TradePartner.entries.associateWith { partner ->
            val status = wrapped(Theme.GOLD)
            val inventory = wrapped(Theme.SOFT)
            val terms = partner.terms
            val exchange = "${terms.rations} raciones por ${terms.wood} de madera · ${tradeTravelTime(terms.travelTicks)}"
            val card = card()
            card.add(ui.label(partner.label, ui.button, Theme.WHITE)).growX().left().row()
            card.add(status).growX().padTop(3f).row()
            card.add(ui.label(exchange, ui.small, Theme.WHITE)).growX().left().padTop(3f).row()
            card.add(inventory).growX().row()
            rows.add(card).padBottom(6f).row()
            PartnerRow(status, inventory)
        }

        rows.add(ui.label("Puestos comerciales", ui.button, Theme.WHITE)).pad(4f, 2f, 5f, 2f).row()
        rows.add(posts).row()
    }

    fun update(snapshot: WorldSnapshot, defendersInPosition: Int) {
        val colony = checkNotNull(snapshot.colony)
        updateShipment(colony, snapshot)
        updateRoutes(colony, snapshot)
        updateDiplomacy(colony, snapshot)
        updatePosts(colony, defendersInPosition)
    }

    private fun updateShipment(colony: ColonySnapshot, snapshot: WorldSnapshot) {
        val pact = colony.tradePact
        if (pact == null) {
            shipmentTitle.setText("Sin envíos en curso")
            if (shipmentDetailRow.actor != null) shipmentDetailRow.setActor(null).padTop(0f)
            return
        }
        val post = colony.buildings.firstOrNull { it.id == pact.postId }
        val origin = post?.origin ?: pact.removedPost
        val terms = "${pact.terms.rations} raciones por ${pact.terms.wood} de madera"
        val exchange = if (origin == null) terms else "$terms · puesto ${coordinates(origin)}"
        val arrival = pact.arrivalTick
        shipmentTitle.setText(if (pact.received) "Último envío a ${pact.partner.label}" else "Envío a ${pact.partner.label}")
        val phase = when {
            pact.received -> "Viaje completado"
            arrival == null && post?.condition == 0 -> "Carga detenida hasta reparar el puesto"
            arrival == null -> "Cargando ${pact.stagedRations} / ${pact.terms.rations} raciones"
            snapshot.tick < arrival -> "En camino · llegada ${snapshot.tradeDateAndTime(arrival)}"
            post?.condition == 0 -> "Raciones entregadas · la madera espera la reparación"
            else -> "Raciones entregadas · madera pendiente de descarga"
        }
        shipmentDetail.setText("$phase\n$exchange")
        if (shipmentDetailRow.actor == null) shipmentDetailRow.setActor(shipmentDetail).padTop(3f)
    }

    private fun updateRoutes(colony: ColonySnapshot, snapshot: WorldSnapshot) {
        val relations = colony.tradeRelations
        for ((partner, row) in partners) {
            val inventory = relations.inventory(partner)
            val restriction = relations.restriction(partner)
            val sites = colony.buildings.filter { relations.routes[it.id]?.partner == partner }
            val hasStandardWood = inventory.hasWoodFor(partner.terms)
            val hasStandardSpace = inventory.hasRoomFor(partner.terms)
            val reduced = TradeLoad.SMALL.terms(partner, inventory)
            val status = when {
                restriction != null -> {
                    val message = restriction.description(snapshot)
                    if (partner == VALLE_DEL_SAUCE && relations.conflict.reliefPostId != null) "$message\nHay una oferta de reapertura."
                    else message
                }
                sites.isEmpty() -> "Falta asignar un puesto a este socio."
                sites.all { it.id in colony.dismantling } -> "Comercio detenido por desmontaje."
                sites.all { it.condition == 0 || it.id in colony.dismantling } -> "El puesto necesita reparación."
                (!hasStandardWood || !hasStandardSpace) && inventory.hasWoodFor(reduced) && inventory.hasRoomFor(reduced) ->
                    "Envío reducido · ${reduced.rations} raciones por ${reduced.wood} de madera"
                !hasStandardWood ->
                    "Tiene ${inventory.wood} de madera. El envío normal requiere ${partner.terms.wood}."
                !hasStandardSpace -> "Necesita espacio para recibir ${partner.terms.rations} raciones."
                else -> "Ruta abierta"
            }
            val routeOpen = status == "Ruta abierta"
            if (!status.contentEquals(row.status.text)) {
                row.status.style.fontColor = Color.valueOf(if (routeOpen) Theme.SOFT else Theme.GOLD)
                row.status.setText(status)
            }
            row.inventory.setText("Madera ${inventory.wood} / ${partner.woodCapacity} · Raciones ${inventory.rations} / ${TradePartner.RATION_CAPACITY}")
        }
    }

    private fun updateDiplomacy(colony: ColonySnapshot, snapshot: WorldSnapshot) {
        val conflict = colony.tradeRelations.conflict
        val raid = conflict.raid
        val event = when {
            raid != null && raid.enteredAt == null -> "Soldados movilizados · entrada a partir del ${snapshot.tradeDateAndTime(raid.entersAt)}"
            raid?.soldiers?.any { it.attacking } == true -> "Incursión · los soldados atacan el puesto"
            raid?.blocked == true -> "Incursión · los soldados tienen el paso bloqueado"
            raid != null -> "Incursión · los soldados marchan hacia el puesto"
            conflict.tension == Tension.WARNING -> JUNCO_WARNING
            conflict.tension == Tension.PROTEST -> "Valle del Sauce protestó por los envíos a Paso del Junco."
            else -> ""
        }
        val concerned = if (event.isEmpty()) emptyList() else colony.colonists.filter { person ->
            colony.tradePolitics.activeReaction(person.id, snapshot.tick, conflict.tension)?.kind == JUNCO_CONCERN
        }
        val text = buildList {
            if (colony.tradeRelations.embargo != null || colony.tradeRelations.valleyDispatched) add(conflict.nextDispatchRisk())
            conflict.precedentsDescription()?.let(::add)
            if (event.isNotEmpty()) add(event)
            if (concerned.isNotEmpty()) add("Preocupación en el puesto del Junco · ${concerned.joinToString { it.name }}")
        }.joinToString("\n")
        if (text.contentEquals(diplomacy.text)) return
        diplomacy.setText(text)
        diplomacyRow.setActor(diplomacy.takeIf { text.isNotEmpty() })
        diplomacyRow.padBottom(if (text.isEmpty()) 0f else 8f)
    }

    private fun updatePosts(colony: ColonySnapshot, defendersInPosition: Int) {
        val current = colony.buildings.filter { it.type == BuildingType.TRADE_POST }.map { site ->
            val status = when {
                site.id in colony.dismantling -> "En desmontaje"
                !site.complete -> "En construcción"
                site.condition == 0 -> "Fuera de servicio"
                site.needsRepair() -> "Necesita reparación"
                else -> "En servicio"
            }
            val condition = if (site.complete) " · ${site.condition / 100} %" else ""
            val garrison = when {
                colony.army.postId != site.id -> ""
                defendersInPosition == 0 -> "\nGuarnición asignada · sin defensores en posición"
                else -> "\nDefensores en posición · $defendersInPosition"
            }
            Post(site.id, site.origin, status + condition + garrison, colony.tradeRelations.routes[site.id])
        }
        if (current == displayedPosts) return
        displayedPosts = current
        posts.clear()
        if (current.isEmpty()) {
            posts.add(wrapped(Theme.SOFT, "Construí un puesto comercial desde Construir → Servicios.")).growX().left()
        }
        for (post in current) {
            val row = card()
            val detail = Table().left()
            val route = post.route
            val name = route?.partner?.label ?: "Sin socio asignado"
            val deliveries = when (route?.completedShipments) {
                null -> ""
                1L -> " · 1 entrega"
                else -> " · ${route.completedShipments} entregas"
            }
            detail.add(wrapped(Theme.WHITE, "$name · ${coordinates(post.cell)}")).growX().row()
            detail.add(wrapped(Theme.SOFT, post.status + deliveries)).growX().row()
            row.add(detail).growX().left().padRight(6f)
            row.add(ui.compactButton("Ver puesto", false) { inspectPost(post.id) }).height(30f)
            posts.add(row).growX().padBottom(4f).row()
        }
    }

    private fun card(): Table = ui.panel(Theme.ROW).pad(7f, 9f, 7f, 9f)

    private fun wrapped(color: String, text: String = ""): Label =
        ui.label(text, ui.small, color).apply { setWrap(true) }

    private fun coordinates(cell: Cell): String = "(${cell.x}, ${cell.y})"
}
