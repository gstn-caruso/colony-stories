package com.colonystories.desktop;

import static com.colonystories.desktop.Theme.*;
import static com.colonystories.simulation.ColonySnapshot.*;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.InputListener;
import com.badlogic.gdx.scenes.scene2d.Touchable;
import com.badlogic.gdx.scenes.scene2d.ui.Cell;
import com.badlogic.gdx.scenes.scene2d.ui.Label;
import com.badlogic.gdx.scenes.scene2d.ui.ProgressBar;
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane;
import com.badlogic.gdx.scenes.scene2d.ui.Table;
import com.badlogic.gdx.scenes.scene2d.ui.TextButton;
import com.badlogic.gdx.utils.Align;
import com.colonystories.economy.ReadEconomy;
import com.colonystories.inspection.Inspection.MindReport;
import com.colonystories.inspection.Inspection.RationReport;
import com.colonystories.simulation.Colony.Activity;
import com.colonystories.simulation.ColonySnapshot.Action;
import com.colonystories.simulation.ColonySnapshot.Colonist;
import com.colonystories.simulation.ColonySnapshot.ProfessionInterest;
import com.colonystories.simulation.ColonySnapshot.Role;
import com.colonystories.simulation.MindState.Decision;
import com.colonystories.simulation.MindState.Trace;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

final class ColonistInspector {
    private static final int SCROLL_GUTTER = 6, RATION_PADDING = 10, EXPERIENCE_WIDTH = 106;
    private static final String ALERT = "efaa91";
    private static final Color MUTED_TEXT = Color.valueOf(SOFT), GOLD_TEXT = Color.valueOf(GOLD),
            ALERT_TEXT = Color.valueOf(ALERT);
    private final ScrollPane pane;
    private final Label role, task, reason, warning, boldness, cargo;
    private final Cell<Label> reasonRow, warningRow, cargoRow, rationReasonsRow;
    private final Label rationStatus, rationSummary, decisionIdeal, rationReasons;
    private final Table rationPanel;
    private final Cell<Table> rationRow;
    private final Meter hunger, health, fatigue;
    private final Map<Role, Label> experience = new EnumMap<>(Role.class);
    private final Map<Decision, TextButton> mindTabs = new EnumMap<>(Decision.class);
    private final Label ideals, mindResult, conscious, preconscious, unconscious, calculation;
    private final Cell<Label> consciousRow, preconsciousRow, unconsciousRow, calculationRow;
    private Decision selectedDecision = Decision.WORK;
    private MindReport mind;

    ColonistInspector(Theme ui, float width, Colonist person, long seed) {
        float textWidth = width - SCROLL_GUTTER;
        var body = new Table().top().left().padRight(SCROLL_GUTTER);
        body.defaults().left().width(textWidth);

        role = ui.label("", ui.small, SOFT);
        body.add(role).padBottom(8).row();
        task = wrapped(ui, ui.hudTitle, WHITE, textWidth);
        body.add(task).row();
        reason = wrapped(ui, ui.small, SOFT, textWidth);
        reasonRow = body.add(reason);
        reasonRow.row();
        warning = wrapped(ui, ui.small, ALERT, textWidth);
        warningRow = body.add(warning);
        warningRow.row();

        body.add(ui.panel(LINE)).height(1).padTop(12).padBottom(9).row();
        var needs = new Table();
        hunger = new Meter(ui, "Hambre", MAX_HUNGER, GOLD);
        health = new Meter(ui, "Salud", MAX_HEALTH, ALERT);
        fatigue = new Meter(ui, "Cansancio", MAX_FATIGUE, GOLD);
        float meterWidth = (textWidth - 24) / 3;
        needs.add(hunger.panel).width(meterWidth).padRight(12);
        needs.add(health.panel).width(meterWidth).padRight(12);
        needs.add(fatigue.panel).width(meterWidth);
        body.add(needs).row();

        boldness = wrapped(ui, ui.small, SOFT, textWidth);
        body.add(boldness).padTop(9).row();
        cargo = wrapped(ui, ui.small, SOFT, textWidth);
        cargoRow = body.add(cargo);
        cargoRow.row();

        rationPanel = ui.panel(DARK).pad(RATION_PADDING);
        float rationWidth = textWidth - RATION_PADDING * 2;
        rationPanel.defaults().left().width(rationWidth);
        var rationHeading = new Table();
        rationHeading.add(ui.label("Última ración", ui.small, GOLD)).left().expandX();
        rationStatus = ui.label("", ui.small, SOFT);
        rationHeading.add(rationStatus).right();
        rationPanel.add(rationHeading).padBottom(5).row();
        rationSummary = wrapped(ui, ui.button, WHITE, rationWidth);
        rationPanel.add(rationSummary).row();
        decisionIdeal = wrapped(ui, ui.small, GOLD, rationWidth);
        rationPanel.add(decisionIdeal).padTop(5).row();
        rationReasons = wrapped(ui, ui.small, SOFT, rationWidth);
        rationReasonsRow = rationPanel.add(rationReasons);
        rationReasonsRow.row();
        rationRow = body.add(rationPanel);
        rationRow.row();

        var mindPanel = ui.panel(DARK).pad(RATION_PADDING);
        mindPanel.defaults().left().width(rationWidth);
        mindPanel.add(ui.label("Aparato psíquico", ui.small, GOLD)).row();
        ideals = wrapped(ui, ui.small, SOFT, rationWidth);
        mindPanel.add(ideals).padBottom(7).row();
        var tabs = new Table();
        tabs.defaults().width(rationWidth / Decision.values().length).height(28);
        addMindTab(ui, tabs, Decision.RATION, "Ración");
        addMindTab(ui, tabs, Decision.WORK, "Trabajo");
        addMindTab(ui, tabs, Decision.REST, "Descanso");
        mindPanel.add(tabs).padBottom(7).row();
        mindResult = wrapped(ui, ui.button, WHITE, rationWidth);
        mindPanel.add(mindResult).row();
        conscious = wrapped(ui, ui.small, SOFT, rationWidth);
        consciousRow = mindPanel.add(conscious);
        consciousRow.row();
        preconscious = wrapped(ui, ui.small, SOFT, rationWidth);
        preconsciousRow = mindPanel.add(preconscious);
        preconsciousRow.row();
        unconscious = wrapped(ui, ui.small, SOFT, rationWidth);
        unconsciousRow = mindPanel.add(unconscious);
        unconsciousRow.row();
        calculation = wrapped(ui, ui.small, WHITE, rationWidth);
        calculationRow = mindPanel.add(calculation);
        calculationRow.row();
        body.add(mindPanel).padTop(12).row();

        body.add(ui.panel(LINE)).height(1).padTop(12).padBottom(9).row();
        body.add(ui.label("Preferencias y experiencia", ui.small, SOFT)).padBottom(5).row();
        body.add(professions(ui, person.professionInterests(seed), textWidth)).row();

        var style = new ScrollPane.ScrollPaneStyle();
        style.vScrollKnob = ui.fill(SOFT);
        style.vScrollKnob.setMinWidth(3);
        pane = new ScrollPane(body, style);
        pane.setScrollingDisabled(true, false);
        pane.setScrollbarsOnTop(true);
        pane.setFadeScrollBars(false);
        pane.addListener(new InputListener() {
            @Override
            public void enter(InputEvent event, float x, float y, int pointer, Actor fromActor) {
                if (pointer == -1) event.getStage().setScrollFocus(pane);
            }

            @Override
            public void exit(InputEvent event, float x, float y, int pointer, Actor toActor) {
                if (pointer == -1 && (toActor == null || !toActor.isDescendantOf(pane))) {
                    event.getStage().setScrollFocus(null);
                }
            }
        });
    }

    ScrollPane pane() {
        return pane;
    }

    void update(Colonist person, long seed, Activity activity, Optional<RationReport> ration, ReadEconomy.View economy,
            MindReport report) {
        role.setText(person.role().label);
        task.setText(activity.description());
        optionalText(reasonRow, reason, person.job().action() == Action.EAT ? "" : activity.reason());
        String needs = activity.lacksFood() ? "Sin comida accesible" : "";
        if (activity.lacksBed()) needs = needs.isEmpty() ? "Sin cama accesible" : "Sin comida ni cama accesibles";
        optionalText(warningRow, warning, needs);
        hunger.set(person.hunger(), person.hunger() * 100 / MAX_HUNGER + " %", person.hunger() >= HUNGER_CRITICAL);
        health.set(person.health(), person.health() + " %", person.health() < MAX_HEALTH);
        fatigue.set(person.fatigue(), person.fatigue() + " / " + MAX_FATIGUE, person.fatigue() >= FATIGUE_REST_THRESHOLD);
        boldness.setText("Osadía " + person.boldness(seed) + " / 4");
        ReadEconomy.Cargo carried = economy.cargo(person.id());
        optionalText(cargoRow, cargo, carried.units() == 0 ? "" : "Carga · " + carried.units() + " / "
                + economy.carryLimit() + " de " + carried.resource().label);
        updateRation(ration);
        mind = report;
        updateMind();
        experience.forEach((profession, label) ->
                label.setText("Nv. " + person.levelIn(profession) + " · " + person.experienceIn(profession) + " XP"));
        pane.invalidateHierarchy();
    }

    private void addMindTab(Theme ui, Table tabs, Decision decision, String label) {
        TextButton tab = ui.compactOption(label, () -> {
            selectedDecision = decision;
            updateMind();
            pane.invalidateHierarchy();
        });
        mindTabs.put(decision, tab);
        tabs.add(tab);
    }

    private void updateMind() {
        if (mind == null) return;
        mindTabs.forEach((category, tab) -> tab.setChecked(category == selectedDecision));
        String profile = "Superyó · ideal del yo\nCompartir " + mind.sharingIdeal()
                + " / 4 · Cumplir el oficio " + mind.workIdeal() + " / 3";
        if (!mind.identification().isEmpty()) profile += "\nIdentificación con " + mind.identification();
        if (mind.repressed()) profile += "\nRepresentación reprimida · guardar comida para sí";
        ideals.setText(profile);
        Trace trace = switch (selectedDecision) {
            case RATION -> mind.ration();
            case WORK -> mind.work();
            case REST -> mind.rest();
        };
        mindResult.setText(trace == null ? "Todavía no tomó una decisión de este tipo."
                : "Tick " + trace.tick() + "\n" + trace.outcome());
        optionalText(consciousRow, conscious, trace == null ? "" : detail("Percepción consciente", trace.conscious()));
        optionalText(preconsciousRow, preconscious,
                trace == null ? "" : detail("Evocación preconsciente", trace.preconscious()));
        optionalText(unconsciousRow, unconscious, trace == null ? "" : detail("Inconsciente", trace.unconscious()));
        optionalText(calculationRow, calculation,
                trace == null ? "" : detail("Yo · principio de realidad", trace.calculation()));
    }

    private static String detail(String title, String text) {
        return text.isEmpty() ? "" : title + "\n" + text;
    }

    private void updateRation(Optional<RationReport> ration) {
        rationRow.setActor(ration.isPresent() ? rationPanel : null);
        rationRow.padTop(ration.isPresent() ? 12 : 0);
        if (ration.isEmpty()) return;
        RationReport report = ration.orElseThrow();
        rationStatus.setText(switch (report.status()) {
            case KEPT -> "";
            case PENDING -> "Pendiente";
            case SHARED -> "Consumida";
            case CANCELLED -> "Cancelada";
        });
        rationStatus.getStyle().fontColor = switch (report.status()) {
            case PENDING -> GOLD_TEXT;
            case CANCELLED -> ALERT_TEXT;
            default -> MUTED_TEXT;
        };
        rationSummary.setText(report.summary());
        decisionIdeal.setText("Ideal de compartir al decidir · " + report.sharingIdeal() + " / 4");
        optionalText(rationReasonsRow, rationReasons, report.reasons());
    }

    private Table professions(Theme ui, Map<Role, ProfessionInterest> interests, float width) {
        var profile = new Table();
        var professions = Role.PROFESSIONS.stream()
                .sorted(Comparator.comparingInt((Role role) -> interests.get(role).ordinal()).reversed()).toList();
        for (Role profession : professions) {
            ProfessionInterest interest = interests.get(profession);
            float interestWidth = 78;
            profile.add(ui.label(profession.label, ui.small, WHITE))
                    .width(width - EXPERIENCE_WIDTH - interestWidth - 16).left().padRight(8);
            profile.add(ui.label(interest.label, ui.small, interest == ProfessionInterest.PASSIONATE ? GOLD : SOFT))
                    .width(interestWidth).left().padRight(8);
            Label value = wrapped(ui, ui.small, SOFT, EXPERIENCE_WIDTH);
            value.setAlignment(Align.right);
            experience.put(profession, value);
            profile.add(value).width(EXPERIENCE_WIDTH).right().row();
        }
        return profile;
    }

    private static Label wrapped(Theme ui, BitmapFont font, String color, float width) {
        Label label = ui.label("", font, color);
        label.setWrap(true);
        label.setWidth(width);
        return label;
    }

    private static void optionalText(Cell<Label> row, Label label, String text) {
        label.setText(text);
        row.setActor(text.isEmpty() ? null : label);
        row.padTop(text.isEmpty() ? 0 : 4);
    }

    private static final class Meter {
        private final Table panel = new Table();
        private final Label value;
        private final ProgressBar meter;
        private final ProgressBar.ProgressBarStyle normal, elevated;
        private final Color emphasis;

        Meter(Theme ui, String caption, int max, String color) {
            normal = style(ui, SOFT);
            elevated = style(ui, color);
            emphasis = Color.valueOf(color);
            meter = new ProgressBar(0, max, 1, false, normal);
            meter.setTouchable(Touchable.disabled);
            value = ui.label("", ui.button, WHITE);
            panel.add(ui.label(caption, ui.small, SOFT)).left().row();
            panel.add(value).left().padBottom(3).row();
            panel.add(meter).minWidth(0).prefWidth(0).height(4).growX();
        }

        void set(int amount, String text, boolean highlight) {
            var style = highlight ? elevated : normal;
            if (meter.getStyle() != style) meter.setStyle(style);
            meter.setValue(amount);
            value.setText(text);
            value.setColor(highlight ? emphasis : Color.WHITE);
        }

        private static ProgressBar.ProgressBarStyle style(Theme ui, String fill) {
            var style = new ProgressBar.ProgressBarStyle(ui.fill(LINE), null);
            style.background.setMinHeight(4);
            style.knobBefore = ui.fill(fill);
            style.knobBefore.setMinHeight(4);
            return style;
        }
    }
}
