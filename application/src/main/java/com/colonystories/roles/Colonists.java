package com.colonystories.roles;

import com.colonystories.UseCase;
import com.colonystories.UseCases;
import com.colonystories.simulation.ColonySnapshot.Role;
import com.colonystories.simulation.WorldState;

public final class Colonists {
    public record RoleRequest(WorldState world, long personId, Role role) {}
    public static final UseCases.Key<RoleRequest, Boolean> ASSIGN_ROLE = new UseCases.Key<>("roles.assign");

    public static void register(UseCases useCases) {
        useCases.register(ASSIGN_ROLE, new AssignRole());
    }

    private Colonists() {}

    private static final class AssignRole implements UseCase<RoleRequest, Boolean> {
        @Override
        public Boolean execute(RoleRequest input) {
            return input.world().colony().assign(input.personId(), input.role());
        }
    }
}
