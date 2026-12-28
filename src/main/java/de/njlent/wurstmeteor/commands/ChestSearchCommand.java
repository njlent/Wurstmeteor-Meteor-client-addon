package de.njlent.wurstmeteor.commands;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import de.njlent.wurstmeteor.modules.misc.ChestSearchModule;
import de.njlent.wurstmeteor.modules.misc.chestsearch.ChestSearchScreen;
import meteordevelopment.meteorclient.commands.Command;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.Utils;
import net.minecraft.commands.suggestions.SuggestionContext;

public class ChestSearchCommand extends Command {
    public ChestSearchCommand() {
        super("chest-search", "Searches the containers you have opened.", "chestsearch", "cs");
    }

    @Override
    public void build(LiteralArgumentBuilder<SuggestionContext> builder) {
        builder.executes(context -> open(""));
        builder.then(argument("search", StringArgumentType.greedyString()).executes(context -> open(StringArgumentType.getString(context, "search"))));
    }

    private static int open(String query) {
        // Closing the chat would close the screen again.
        Utils.screenToOpen = new ChestSearchScreen(Modules.get().get(ChestSearchModule.class), query);
        return SINGLE_SUCCESS;
    }
}
