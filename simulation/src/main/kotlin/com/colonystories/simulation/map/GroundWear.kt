package com.colonystories.simulation.map

data class GroundWear(val wear: Int, val footsteps: Int) {
    init {
        require(wear in 0..MAX_WEAR && footsteps >= 0 && (wear > 0 || footsteps > 0)) {
            "Desgaste del suelo inválido"
        }
    }

    val intensity: Int
        get() = when {
            wear >= 24 -> 3
            wear >= 18 -> 2
            wear >= 12 -> 1
            else -> 0
        }

    internal fun needsTrailRepair(): Boolean = wear in 12..18

    internal fun repairTrail(): GroundWear = copy(wear = MAX_WEAR)

    internal fun finishDay(): GroundWear? {
        val nextWear = if (footsteps == 0) wear - 2 else wear + minOf(footsteps, MAX_WEAR - wear)
        return if (nextWear > 0) GroundWear(nextWear, 0) else null
    }

    companion object {
        private const val MAX_WEAR = 24
    }
}
