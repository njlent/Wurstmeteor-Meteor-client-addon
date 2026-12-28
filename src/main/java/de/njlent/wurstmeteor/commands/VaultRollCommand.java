package de.njlent.wurstmeteor.commands;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import de.njlent.wurstmeteor.modules.world.VaultRollModule;
import meteordevelopment.meteorclient.commands.Command;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.commands.arguments.IdentifierArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

public class VaultRollCommand extends Command {
    public VaultRollCommand() {
        super("vault-roll", "Predicts the loot of trial chamber vaults.", "vaultroll");
    }

    @Override
    public void build(LiteralArgumentBuilder<SuggestionContext> builder) {
        builder.executes(run(VaultRollModule::printStatus));
        builder.then(literal("status").executes(run(VaultRollModule::printStatus)));
        for (String name : new String[]{"help", "setup"}) builder.then(literal(name).executes(run(VaultRollModule::printHelp)));
        builder.then(literal("reset").executes(run(VaultRollModule::reset)));
        builder.then(literal("resetall").executes(run(VaultRollModule::resetAll)));

        LiteralArgumentBuilder<SuggestionContext> fresh = literal("fresh").executes(run(module -> module.setFresh(module.getMode())));
        LiteralArgumentBuilder<SuggestionContext> mode = literal("mode");
        LiteralArgumentBuilder<SuggestionContext> observe = literal("observe");
        for (VaultRollModule.Mode value : VaultRollModule.Mode.values()) {
            String name = value.name().toLowerCase(Locale.ROOT);
            fresh.then(literal(name).executes(run(module -> module.setFresh(value))));
            mode.then(literal(name).executes(run(module -> module.setMode(value))));
            builder.then(literal(name).executes(run(module -> module.setMode(value))));
            observe.then(literal(name).then(items().executes(context -> run(module -> module.observe(value, StringArgumentType.getString(context, "items"))).run(context))));
        }
        observe.then(items().executes(context -> run(module -> module.observe(module.getMode(), StringArgumentType.getString(context, "items"))).run(context)));
        builder.then(fresh).then(mode).then(observe);

        for (String name : new String[]{"resync", "refresh"}) {
            LiteralArgumentBuilder<SuggestionContext> resync = literal(name)
                .executes(run(module -> module.synchronize(module.getSynchronizationHorizon())))
                .then(argument("horizon", IntegerArgumentType.integer(1000, 1_000_000))
                    .suggests((context, suggestions) -> SuggestionContext.suggest(new String[]{"1000", "100000", "1000000"}, suggestions))
                    .executes(context -> run(module -> module.synchronize(IntegerArgumentType.getInteger(context, "horizon"))).run(context)));
            for (VaultRollModule.Mode value : VaultRollModule.Mode.values()) {
                resync.then(literal(value.name().toLowerCase(Locale.ROOT)).executes(run(module -> {
                    module.setMode(value);
                    module.synchronize(module.getSynchronizationHorizon());
                })));
            }
            builder.then(resync);
        }

        builder.then(literal("seed")
            .executes(run(VaultRollModule::printSeed))
            .then(literal("clear").executes(run(module -> {
                module.setSeed("");
                module.info("Removed the saved seed.");
            })))
            .then(argument("seed", StringArgumentType.greedyString()).executes(context -> run(module -> {
                module.setSeed(StringArgumentType.getString(context, "seed"));
                module.printSeed();
            }).run(context))));

        builder.then(literal("target")
            .then(literal("clear").executes(run(VaultRollModule::clearTarget)))
            .then(item()
                .executes(context -> run(module -> module.setTarget(getItem(context), 0)).run(context))
                .then(argument("count", IntegerArgumentType.integer(1))
                    .executes(context -> run(module -> module.setTarget(getItem(context), IntegerArgumentType.getInteger(context, "count"))).run(context)))));

        builder.then(literal("search").then(search()));
        builder.then(literal("next").then(argument("openings", IntegerArgumentType.integer(1, 100_000))
            .executes(context -> run(module -> module.printUpcoming(IntegerArgumentType.getInteger(context, "openings"))).run(context))));
        builder.then(search());
    }

    private RequiredArgumentBuilder<SuggestionContext, Identifier> search() {
        return item()
            .executes(context -> run(module -> module.search(getItem(context), 0)).run(context))
            .then(argument("count", IntegerArgumentType.integer(1))
                .executes(context -> run(module -> module.search(getItem(context), IntegerArgumentType.getInteger(context, "count"))).run(context)));
    }

    private static RequiredArgumentBuilder<SuggestionContext, Identifier> item() {
        return argument("item", IdentifierArgument.id()).suggests((context, suggestions) -> SuggestionContext.suggestResource(
            Modules.get().get(VaultRollModule.class).possibleItems().stream().map(BuiltInRegistries.ITEM::getKey), suggestions));
    }

    private static Identifier getItem(CommandContext<SuggestionContext> context) {
        return context.getArgument("item", Identifier.class);
    }

    private static RequiredArgumentBuilder<SuggestionContext, String> items() {
        return argument("items", StringArgumentType.greedyString()).suggests((context, suggestions) -> suggestItems(suggestions));
    }

    /** Completes the last entry of a list like <code>emerald=7,diamond</code>. */
    private static CompletableFuture<Suggestions> suggestItems(SuggestionsBuilder builder) {
        String text = builder.getRemaining();
        int start = Math.max(text.lastIndexOf(','), text.lastIndexOf(' ')) + 1;
        if (text.indexOf('=', start) != -1) return Suggestions.empty();
        return SuggestionContext.suggest(Modules.get().get(VaultRollModule.class).possibleItems().stream().map(item -> BuiltInRegistries.ITEM.getKey(item).getPath() + "="),
            builder.createOffset(builder.getStart() + start));
    }

    private com.mojang.brigadier.Command<SuggestionContext> run(Consumer<VaultRollModule> action) {
        return context -> {
            VaultRollModule module = Modules.get().get(VaultRollModule.class);
            if (module.isLoaded()) action.accept(module);
            else error("Turn on (highlight)%s(default) first.", module.title);
            return SINGLE_SUCCESS;
        };
    }
}
