package com.colonystories.simulation.colony.social

import com.colonystories.simulation.colony.ColonySnapshot
import com.colonystories.simulation.colony.ColonySnapshot.Action
import com.colonystories.simulation.colony.ColonySnapshot.Colonist
import com.colonystories.simulation.colony.ColonySnapshot.Role
import com.colonystories.simulation.colony.social.Relationship.Direction
import com.colonystories.simulation.colony.social.Relationship.FoodGesture
import com.colonystories.simulation.map.Cell
import java.util.NavigableMap

/** Actualiza la confianza entre colonos y registra los encuentros que la modifican. */
internal class ColonySocial(
    state: ColonySnapshot,
    private val seed: Long,
    private val people: NavigableMap<Long, Colonist>,
    private val withinTwoWalkableSteps: (Cell, Cell) -> Boolean,
) {
    private val relationships = state.relationships.toMutableMap()
    private val chronicle = ArrayDeque(state.chronicle)
    var lastConversation = state.lastConversation
        private set

    fun relationships(): Map<Direction, Relationship> = relationships

    fun chronicle(): List<ChronicleEntry> = chronicle

    fun trust(fromId: Long, toId: Long): Int = relationships[Direction(fromId, toId)]?.trust ?: 0

    fun workCompany(personId: Long, destination: Cell, profession: Role): Int =
        company(personId) { it.role == profession || withinTwoWalkableSteps(destination, it.position) }

    fun restingCompany(personId: Long, siteId: Long, inside: List<Cell>): Int =
        company(personId) {
            (it.job.action == Action.REST && it.job.buildingId == siteId) || it.position in inside
        }

    private fun company(personId: Long, nearby: (Colonist) -> Boolean): Int {
        var trusted = false
        var distrusted = false
        for (other in people.values) {
            if (other.id == personId) continue
            val trust = trust(personId, other.id)
            if (trust == 0 || !nearby(other)) continue
            if (trust > 0) trusted = true else distrusted = true
            if (trusted && distrusted) return 0
        }
        return when {
            trusted -> 1
            distrusted -> -1
            else -> 0
        }
    }

    fun converse(tick: Long, canTalk: (Long) -> Boolean) {
        val previous = lastConversation
        if (previous != null && tick - previous.tick < CONVERSATION_INTERVAL) return
        for (first in people.values) {
            if (!canTalk(first.id)) continue
            val idle = idleForConversation(first)
            val working = workingOnSite(first)
            if (!idle && !working) continue
            val second = people.tailMap(first.id, false).values.asSequence()
                .filter {
                    canTalk(it.id) &&
                        ((idle && idleForConversation(it)) || (working && workingOnSite(it))) &&
                        (trust(first.id, it.id) > -STRONG_TRUST || trust(it.id, first.id) > -STRONG_TRUST) &&
                        withinTwoWalkableSteps(first.position, it.position)
                }
                .maxByOrNull { trust(first.id, it.id) + trust(it.id, first.id) } ?: continue
            recordConversation(first, second, tick, previous)
            return
        }
    }

    private fun recordConversation(first: Colonist, second: Colonist, tick: Long, previous: Conversation?) {
        val forward = Direction(first.id, second.id)
        val reverse = Direction(second.id, first.id)
        val firstTrust = relationships[forward] ?: Relationship.NEUTRAL
        val secondTrust = relationships[reverse] ?: Relationship.NEUTRAL
        val lastTieStarter = previous?.lastTieStarterId?.takeIf { it == first.id || it == second.id }
        val tied = firstTrust.trust == secondTrust.trust
        val firstStarts = when {
            tied -> lastTieStarter != first.id
            else -> firstTrust.trust > secondTrust.trust
        }

        val topic =
            if (previous?.topic == Conversation.Topic.SHARING) Conversation.Topic.DUTY
            else Conversation.Topic.SHARING
        val firstIdeal = topic.ideal(first, seed)
        val secondIdeal = topic.ideal(second, seed)
        val firstFavors = firstIdeal >= 2
        val secondFavors = secondIdeal >= 2
        if (firstFavors == secondFavors) {
            relationships[forward] = firstTrust.adjust(1)
            relationships[reverse] = secondTrust.adjust(1)
        } else if (firstIdeal - secondIdeal >= 2) {
            relationships[forward] = firstTrust.adjust(-1)
        } else if (secondIdeal - firstIdeal >= 2) {
            relationships[reverse] = secondTrust.adjust(-1)
        }
        val initiatorId = if (firstStarts) first.id else second.id
        val conversation = Conversation(
            tick,
            topic,
            initiatorId,
            if (firstStarts) second.id else first.id,
            if (firstStarts) firstFavors else secondFavors,
            if (firstStarts) secondFavors else firstFavors,
            if (tied) initiatorId else lastTieStarter,
        )
        lastConversation = conversation
        val firstChange = (relationships[forward] ?: Relationship.NEUTRAL).trust - firstTrust.trust
        val secondChange = (relationships[reverse] ?: Relationship.NEUTRAL).trust - secondTrust.trust
        recordChronicle(
            ChronicleEntry.Talk(
                tick,
                conversation.initiatorId,
                conversation.listenerId,
                topic,
                agreed = firstFavors == secondFavors,
                actorTrustChange = if (firstStarts) firstChange else secondChange,
                otherTrustChange = if (firstStarts) secondChange else firstChange,
            )
        )
    }

    private fun idleForConversation(person: Colonist): Boolean {
        val job = person.job
        return job.action == Action.IDLE ||
            (job.action == Action.SHELTER && job.destination == person.position)
    }

    private fun workingOnSite(person: Colonist): Boolean =
        person.job.reason.chosenWork() && person.position == person.job.nextGoal()

    fun recordFoodGesture(fromId: Long, toId: Long, tick: Long, kind: FoodGesture.Kind) {
        val direction = Direction(fromId, toId)
        val previous = relationships[direction] ?: Relationship.NEUTRAL
        val updated = previous.adjust(kind.trustChange, FoodGesture(tick, kind))
        relationships[direction] = updated
        recordChronicle(ChronicleEntry.Food(tick, toId, fromId, kind, updated.trust - previous.trust))
    }

    fun recordCare(child: Long, carer: Long) {
        val direction = Direction(child, carer)
        relationships[direction] = (relationships[direction] ?: Relationship.NEUTRAL).adjust(2)
    }

    fun recordChronicle(entry: ChronicleEntry) {
        if (chronicle.size == ColonySnapshot.CHRONICLE_LIMIT) chronicle.removeFirst()
        chronicle.addLast(entry)
    }

    private companion object {
        const val CONVERSATION_INTERVAL = 120
        const val STRONG_TRUST = 2
    }
}
