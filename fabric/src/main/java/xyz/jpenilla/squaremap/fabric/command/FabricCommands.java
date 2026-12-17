package xyz.jpenilla.squaremap.fabric.command;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.tree.CommandNode;
import io.leangen.geantyref.TypeToken;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.ParseContext;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.arguments.coordinates.ColumnPosArgument;
import net.minecraft.commands.arguments.coordinates.Coordinates;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionProviderCheck;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.framework.qual.DefaultQualifier;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.SenderMapper;
import org.incendo.cloud.brigadier.BrigadierManagerHolder;
import org.incendo.cloud.brigadier.CloudBrigadierCommand;
import org.incendo.cloud.brigadier.CloudBrigadierManager;
import org.incendo.cloud.brigadier.parser.WrappedBrigadierParser;
import org.incendo.cloud.context.CommandContext;
import org.incendo.cloud.context.CommandInput;
import org.incendo.cloud.execution.ExecutionCoordinator;
import org.incendo.cloud.help.result.CommandEntry;
import org.incendo.cloud.internal.CommandRegistrationHandler;
import org.incendo.cloud.parser.ArgumentParseResult;
import org.incendo.cloud.parser.ArgumentParser;
import org.incendo.cloud.parser.ParserDescriptor;
import org.incendo.cloud.parser.standard.IntegerParser;
import org.incendo.cloud.parser.standard.StringParser;
import xyz.jpenilla.squaremap.common.command.BrigadierSetup;
import xyz.jpenilla.squaremap.common.command.Commander;
import xyz.jpenilla.squaremap.common.command.PlatformCommands;
import xyz.jpenilla.squaremap.common.command.PlayerCommander;

import static org.incendo.cloud.brigadier.util.BrigadierUtil.buildRedirect;

@DefaultQualifier(NonNull.class)
@Singleton
public final class FabricCommands implements PlatformCommands {
    @Inject
    private FabricCommands() {
    }

    @Override
    public CommandManager<Commander> createCommandManager() {
        final FabricBrigadier bridge = new FabricBrigadier();
        BrigadierSetup.setup(bridge);
        final var brigadier = bridge.brigadierManager();
        brigadier.registerMapping(TypeToken.get(PlayerSelectorParser.class), builder ->
            builder.toConstant(EntityArgument.player()));
        brigadier.registerMapping(new TypeToken<IntegerParser<Commander>>() {}, builder ->
            builder.to(parser -> IntegerArgument.integer(parser.range().minInt(), parser.range().maxInt())));
        brigadier.registerMapping(new TypeToken<StringParser<Commander>>() {}, builder -> {
            builder.to(parser -> switch (parser.stringMode()) {
                case SINGLE -> StringArgument.word();
                case QUOTED -> StringArgument.string();
                case GREEDY, GREEDY_FLAG_YIELDING -> StringArgument.greedyString();
            });
            builder.suggestedByConstant(bridge.helpSuggestions());
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) ->
            bridge.registerCommands(dispatcher));
        return bridge;
    }

    @Override
    public ParserDescriptor<Commander, BlockPos> columnPosParser() {
        final var parser = new WrappedBrigadierParser<Commander, Coordinates>(ColumnPosArgument.columnPos());
        return ParserDescriptor.of(parser, Coordinates.class).mapSuccess(BlockPos.class, (context, coords) ->
            CompletableFuture.completedFuture(coords.getBlockPos(source(context))));
    }

    @Override
    public ParserDescriptor<Commander, ServerPlayer> singlePlayerSelectorParser() {
        return ParserDescriptor.of(new PlayerSelectorParser(), ServerPlayer.class);
    }

    @Override
    public Optional<ServerPlayer> extractPlayer(final String argName, final CommandContext<Commander> context) {
        return context.<ServerPlayer>optional(argName).or(() -> context.sender() instanceof PlayerCommander player
            ? Optional.of(player.player())
            : Optional.empty());
    }

    private static CommandSourceStack source(final CommandContext<Commander> context) {
        return ((FabricCommander) context.sender()).stack();
    }

    private static final class PlayerSelectorParser implements ArgumentParser<Commander, ServerPlayer> {
        private static final EntityArgument SINGLE_PLAYER = new EntityArgument(true, true);

        @Override
        public ArgumentParseResult<ServerPlayer> parse(final CommandContext<Commander> context, final CommandInput input) {
            final CommandSourceStack source = source(context);
            final StringReader reader = new StringReader(input.input());
            reader.setCursor(input.cursor());
            try {
                final var selector = SINGLE_PLAYER.parse(reader, ParseContext.of(source));
                final ServerPlayer player = selector.findSinglePlayer(source);
                input.cursor(reader.getCursor());
                return ArgumentParseResult.success(player);
            } catch (final CommandSyntaxException ex) {
                return ArgumentParseResult.failure(ex);
            }
        }
    }

    // Cloud's Fabric adapter still references SharedSuggestionProvider, which Minecraft 26.4 removed.
    private static final class FabricBrigadier extends CommandManager<Commander>
        implements BrigadierManagerHolder<Commander, CommandSourceStack> {
        private final CloudBrigadierManager<Commander, CommandSourceStack> brigadier;

        FabricBrigadier() {
            super(ExecutionCoordinator.simpleCoordinator(), CommandRegistrationHandler.nullCommandRegistrationHandler());
            this.brigadier = new CloudBrigadierManager<>(this, SenderMapper.create(
                FabricCommander::from,
                sender -> ((FabricCommander) sender).stack()
            ));
        }

        @Override
        public CloudBrigadierManager<Commander, CommandSourceStack> brigadierManager() {
            return this.brigadier;
        }

        @Override
        public boolean hasBrigadierManager() {
            return true;
        }

        @Override
        public boolean hasPermission(final Commander sender, final String permission) {
            return permission.isEmpty() || sender.hasPermission(permission);
        }

        SuggestionProvider<CommandSourceStack> helpSuggestions() {
            final var help = this.createHelpHandler();
            return SuggestionProviders.serverOnly((server, context, builder) -> {
                if (!(context.getSource().entity() instanceof ServerPlayer player)) {
                    return Suggestions.empty();
                }
                final var syntax = help.queryRootIndex(FabricCommander.from(player.createCommandSourceStack()))
                    .entries().stream().map(CommandEntry::syntax);
                return SuggestionContext.suggest(syntax, builder);
            });
        }

        void registerCommands(final CommandDispatcher<CommandSourceStack> dispatcher) {
            this.lockRegistration();
            final var execute = new CloudBrigadierCommand<>(this, this.brigadier);
            for (final var command : this.commands()) {
                final var root = command.rootComponent();
                final var cloudNode = this.brigadier.literalBrigadierNodeFactory().createNode(root.name(), command, execute);
                final var node = vanillaNode(cloudNode);
                dispatcher.getRoot().addChild(node);
                for (final String alias : root.alternativeAliases()) {
                    dispatcher.getRoot().addChild(buildRedirect(alias, node));
                }
            }
        }

        private static CommandNode<CommandSourceStack> vanillaNode(final CommandNode<CommandSourceStack> node) {
            // The vanilla suggestion tree needs serializable conditions; Cloud still checks Fabric permissions at execution.
            final var builder = node.createBuilder().requires(PermissionProviderCheck.ALWAYS_PASS.cast());
            final var execute = node.getCommand();
            if (execute != null) {
                builder.executes(context -> {
                    if (!node.canUse(context.getSource())) {
                        throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownCommand().create();
                    }
                    return execute.run(context);
                });
            }
            node.getChildren().forEach(child -> builder.then(vanillaNode(child)));
            return builder.build();
        }
    }
}
