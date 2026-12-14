package me.mioclient;

import com.mojang.brigadier.arguments.StringArgumentType;
import me.mioclient.module.client.CogFix;
import net.minecraft.command.CommandSource;

/** ;cogfix [save|load|list|delete|export|import] - see {@link CogFix}. */
public final class CogFixCommand extends Feature {

    public CogFixCommand() {
        super("cogfix");
    }

    private static CogFix mod() {
        return (CogFix) BaritoneHelper_3.baritoneHelper_4.getModule117(CogFix.class);
    }

    @Override
    public void exec(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSource> root) {
        root.executes(c -> {
            mod().quick();
            return 1;
        });

        root.then(Feature.literal("save")
                .executes(c -> {
                    mod().save(null);
                    return 1;
                })
                .then(Feature.argument("name", StringArgumentType.word()).executes(c -> {
                    mod().save((String) c.getArgument("name", String.class));
                    return 1;
                })));

        root.then(Feature.literal("load")
                .executes(c -> {
                    mod().load(null);
                    return 1;
                })
                .then(Feature.argument("name", StringArgumentType.word())
                        .suggests((c, b) -> CommandSource.suggestMatching(mod().names().stream(), b))
                        .executes(c -> {
                            mod().load((String) c.getArgument("name", String.class));
                            return 1;
                        })));

        root.then(Feature.literal("delete")
                .then(Feature.argument("name", StringArgumentType.word())
                        .suggests((c, b) -> CommandSource.suggestMatching(mod().names().stream(), b))
                        .executes(c -> {
                            mod().delete((String) c.getArgument("name", String.class));
                            return 1;
                        })));

        root.then(Feature.literal("list").executes(c -> {
            mod().list();
            return 1;
        }));

        root.then(Feature.literal("export").executes(c -> {
            mod().export();
            return 1;
        }));

        root.then(Feature.literal("import")
                .executes(c -> {
                    mod().importFromClipboard(null);
                    return 1;
                })
                .then(Feature.argument("name", StringArgumentType.word()).executes(c -> {
                    mod().importFromClipboard((String) c.getArgument("name", String.class));
                    return 1;
                })));
    }
}
