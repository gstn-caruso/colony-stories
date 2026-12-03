package com.colonystories.roles;

import com.colonystories.UseCase;
import com.colonystories.simulation.ColonySnapshot.Role;
import com.colonystories.simulation.WorldState;

public final class Colonists {
    private Colonists() {}

    public record AssignRole(long personId, Role role) implements UseCase<WorldState, Boolean> {
        @Override
        public Boolean execute(WorldState world) {
            return world.colony().assign(personId, role);
        }
    }
}
