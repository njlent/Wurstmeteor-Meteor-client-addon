package de.njlent.wurstmeteor.commands;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import de.njlent.wurstmeteor.modules.world.VillagerRollModule;
import meteordevelopment.meteorclient.commands.Command;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.commands.arguments.IdentifierArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.resources.Identifier;

import java.util.function.Consumer;

public class VillagerRollCommand extends Command {
    public VillagerRollCommand() {
        super("villager-roll", "Predicts the trades of librarians.", "villageroll");
    }

    @Override
    public void build(LiteralArgumentBuilder<SuggestionContext> builder) {
        builder.executes(run(VillagerRollModule::printStatus));
        builder.then(literal("status").executes(run(VillagerRollModule::printStatus)));
        for (String name : new String[]{"help", "setup"}) builder.then(literal(name).executes(run(VillagerRollModule::printHelp)));
        builder.then(literal("reset").executes(run(VillagerRollModule::reset)));
        builder.then(literal("fresh").executes(run(VillagerRollModule::setFresh)));

        for (String name : new String[]{"resync", "refresh"}) {
            builder.then(literal(name)
                .executes(run(module -> module.synchronize(module.getSynchronizationHorizon())))
                .then(argument("horizon", IntegerArgumentType.integer(1000, 1_000_000))
                    .suggests((context, suggestions) -> SuggestionContext.suggest(new String[]{"1000", "100000", "1000000"}, suggestions))
                    .executes(context -> run(module -> module.synchronize(IntegerArgumentType.getInteger(context, "horizon"))).run(context))));
        }

        builder.then(literal("seed")
            .executes(run(VillagerRollModule::printSeed))
            .then(literal("clear").executes(run(module -> {
                module.setSeed("");
                module.info("Removed the saved seed.");
            })))
            .then(argument("seed", StringArgumentType.greedyString()).executes(context -> run(module -> {
                module.setSeed(StringArgumentType.getString(context, "seed"));
                module.printSeed();
            }).run(context))));

        builder.then(literal("target")
            .then(literal("clear").executes(run(VillagerRollModule::clearTarget)))
            .then(enchantment()
                .executes(context -> run(module -> module.setTarget(getEnchantment(context), 0)).run(context))
                .then(argument("level", IntegerArgumentType.integer(1))
                    .executes(context -> run(module -> module.setTarget(getEnchantment(context), getInt(context, "level"))).run(context)))));

        builder.then(literal("next").then(argument("rolls", IntegerArgumentType.integer(1, 100_000))
            .executes(context -> run(module -> module.printUpcoming(getInt(context, "rolls"))).run(context))));

        builder.then(enchantment()
            .executes(context -> run(module -> module.search(getEnchantment(context), 0, 0)).run(context))
            .then(literal("maxprice").then(argument("price", IntegerArgumentType.integer(1))
                .executes(context -> run(module -> module.search(getEnchantment(context), 0, getInt(context, "price"))).run(context))))
            .then(argument("level", IntegerArgumentType.integer(1))
                .executes(context -> run(module -> module.search(getEnchantment(context), getInt(context, "level"), 0)).run(context))
                .then(literal("maxprice").then(argument("price", IntegerArgumentType.integer(1))
                    .executes(context -> run(module -> module.search(getEnchantment(context), getInt(context, "level"), getInt(context, "price"))).run(context))))));
    }

    private static RequiredArgumentBuilder<SuggestionContext, Identifier> enchantment() {
        return argument("enchantment", IdentifierArgument.id()).suggests((context, suggestions) -> SuggestionContext.suggestResource(
            Modules.get().get(VillagerRollModule.class).enchantments().stream().map(holder -> Identifier.parse(holder.getRegisteredName())), suggestions));
    }

    private static Identifier getEnchantment(CommandContext<SuggestionContext> context) {
        return context.getArgument("enchantment", Identifier.class);
    }

    private static int getInt(CommandContext<SuggestionContext> context, String name) {
        return IntegerArgumentType.getInteger(context, name);
    }

    private com.mojang.brigadier.Command<SuggestionContext> run(Consumer<VillagerRollModule> action) {
        return context -> {
            VillagerRollModule module = Modules.get().get(VillagerRollModule.class);
            if (module.isLoaded()) action.accept(module);
            else error("Turn on (highlight)%s(default) first.", module.title);
            return SINGLE_SUCCESS;
        };
    }
}
