package de.njlent.wurstmeteor.modules.movement;

import de.njlent.wurstmeteor.WurstMeteorAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.movement.Flight;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.phys.Vec3;

public class CreativeFlightModule extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Boolean> antiKick = sgGeneral.add(new BoolSetting.Builder()
        .name("anti-kick")
        .description("Makes you briefly fall and rise to reset fly kick timers.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Integer> antiKickInterval = sgGeneral.add(new IntSetting.Builder()
        .name("anti-kick-interval")
        .description("How often anti-kick runs, in ticks. Most servers kick after 80 ticks.")
        .defaultValue(70)
        .range(5, 80)
        .sliderRange(5, 80)
        .build()
    );

    private final Setting<Double> antiKickDistance = sgGeneral.add(new DoubleSetting.Builder()
        .name("anti-kick-distance")
        .description("How far anti-kick moves you each pulse. Most servers need at least 0.032 blocks.")
        .defaultValue(0.035)
        .min(0.01)
        .sliderRange(0.01, 0.2)
        .decimalPlaces(3)
        .build()
    );

    private final Setting<Boolean> startFlyingImmediately = sgGeneral.add(new BoolSetting.Builder()
        .name("start-flying-immediately")
        .description("Starts flying when the module is enabled instead of waiting for a double jump.")
        .defaultValue(false)
        .build()
    );

    private int tickCounter;

    public CreativeFlightModule() {
        super(WurstMeteorAddon.CATEGORY, "creative-flight", "Enables creative-style flight, including optional anti-kick pulses.");
    }

    @Override
    public void onActivate() {
        tickCounter = 0;

        Flight flight = Modules.get().get(Flight.class);
        if (flight != null && flight.isActive()) flight.toggle();

        if (startFlyingImmediately.get() && mc.player != null) {
            Abilities abilities = mc.player.getAbilities();
            abilities.mayfly = true;
            abilities.flying = true;
        }
    }

    @Override
    public void onDeactivate() {
        if (mc.player == null) return;

        Abilities abilities = mc.player.getAbilities();
        boolean creative = abilities.instabuild;

        abilities.flying = creative && !mc.player.onGround();
        abilities.mayfly = creative;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null) return;

        Abilities abilities = mc.player.getAbilities();
        abilities.mayfly = true;

        if (antiKick.get() && abilities.flying) doAntiKick();
    }

    private void doAntiKick() {
        // Moving up or down by hand already resets the kick timer.
        if (mc.options.keyJump.isDown() || mc.options.keyShift.isDown()) return;

        if (tickCounter > antiKickInterval.get() + 1) tickCounter = 0;

        switch (tickCounter) {
            case 0 -> {
                if (mc.player.getDeltaMovement().y <= -antiKickDistance.get()) tickCounter = 2;
                else addMotionY(-antiKickDistance.get());
            }
            case 1 -> addMotionY(antiKickDistance.get());
            default -> {
            }
        }

        tickCounter++;
    }

    private void addMotionY(double motionY) {
        Vec3 velocity = mc.player.getDeltaMovement();
        mc.player.setDeltaMovement(velocity.x, velocity.y + motionY, velocity.z);
    }
}
