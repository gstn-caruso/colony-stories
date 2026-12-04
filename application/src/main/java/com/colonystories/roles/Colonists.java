package com.colonystories.roles;

import com.colonystories.UseCase;
import com.colonystories.UseCases;
import com.colonystories.simulation.ColonySnapshot.Role;
import com.colonystories.simulation.WorldState;

public final class Colonists {
    public record RoleRequest(WorldState world, long personId, Role role) {}
    public static final UseCases.Key<RoleRequest, Boolean> ASSIGN_ROLE = new UseCases.Key<>("roles.assign");
    public record ProfessionSlots(WorldState world, Role role, int slots) {}
    public static final UseCases.Key<ProfessionSlots, Boolean> SET_PROFESSION_SLOTS =
            new UseCases.Key<>("roles.setProfessionSlots");

    public static void register(UseCases useCases) {
        useCases.register(ASSIGN_ROLE, new AssignRole());
        useCases.register(SET_PROFESSION_SLOTS, new SetProfessionSlots());
    }

    private Colonists() {}

    private static final class AssignRole implements UseCase<RoleRequest, Boolean> {
        @Override
        public Boolean execute(RoleRequest input) {
            return input.world().colony().assign(input.personId(), input.role());
        }
    }

    private static final class SetProfessionSlots implements UseCase<ProfessionSlots, Boolean> {
        @Override
        public Boolean execute(ProfessionSlots input) {
            return input.world().colony().setProfessionSlots(input.role(), input.slots());
        }
    }
}
