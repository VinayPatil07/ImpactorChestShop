package net.impactdev.chestshop;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.block.entity.SignBlockEntity;
import net.minecraft.block.entity.SignText;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.NamedScreenHandlerFactory;
import net.minecraft.screen.SimpleNamedScreenHandlerFactory;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

public class ShopMod implements ModInitializer {
    public static final String MOD_ID = "impactor-chestshop";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    public static MinecraftServer SERVER_INSTANCE;

    public static BigDecimal TAX_LOW = BigDecimal.valueOf(0.04);
    public static BigDecimal TAX_MID = BigDecimal.valueOf(0.07);
    public static BigDecimal TAX_HIGH = BigDecimal.valueOf(0.10);

    private static final Set<String> TRUSTED_SELLERS = new HashSet<>();
    private static final Set<String> MUTED_SELLERS = new HashSet<>();
    private static final File TRUSTED_FILE = new File("config/shop_trusted.txt");
    private static final File MUTED_FILE = new File("config/shop_muted.txt");
    private static final File LOG_FILE = new File("config/shop_logs.txt");

    @Override
    public void onInitialize() {
        LOGGER.info("Impactor ChestShop Loaded!");
        loadConfig();

        ServerLifecycleEvents.SERVER_STARTED.register(server -> SERVER_INSTANCE = server);

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {

            dispatcher.register(CommandManager.literal("shophistory")
                    .executes(context -> {
                        ServerPlayerEntity player = context.getSource().getPlayer();
                        if (player == null) return 0;

                        showHistory(player);
                        return 1;
                    })
            );

            dispatcher.register(CommandManager.literal("shopnotify")
                    .executes(context -> {
                        ServerPlayerEntity player = context.getSource().getPlayer();
                        if (player == null) return 0;

                        String uuid = player.getUuidAsString();
                        if (MUTED_SELLERS.contains(uuid)) {
                            MUTED_SELLERS.remove(uuid);
                            player.sendMessage(Text.literal("§aShop Notifications ENABLED!"), false);
                        } else {
                            MUTED_SELLERS.add(uuid);
                            player.sendMessage(Text.literal("§cShop Notifications DISABLED!"), false);
                        }
                        saveConfig();
                        return 1;
                    })
            );

            dispatcher.register(CommandManager.literal("shoptax")
                    .requires(source -> source.hasPermissionLevel(4))
                    .then(CommandManager.literal("info")
                            .executes(context -> {
                                context.getSource().sendMessage(Text.literal("§eCurrent Tax Rates:"));
                                context.getSource().sendMessage(Text.literal("§7Low (<$500): §a" + (TAX_LOW.doubleValue() * 100) + "%"));
                                context.getSource().sendMessage(Text.literal("§7Mid: §a" + (TAX_MID.doubleValue() * 100) + "%"));
                                context.getSource().sendMessage(Text.literal("§7High (>$5000): §a" + (TAX_HIGH.doubleValue() * 100) + "%"));
                                return 1;
                            })
                    )
                    .then(CommandManager.argument("tier", StringArgumentType.word())
                            .then(CommandManager.argument("rate", DoubleArgumentType.doubleArg(0, 1.0))
                                    .executes(context -> {
                                        String tier = StringArgumentType.getString(context, "tier");
                                        double val = DoubleArgumentType.getDouble(context, "rate");
                                        BigDecimal newRate = BigDecimal.valueOf(val);

                                        if(tier.equalsIgnoreCase("low")) TAX_LOW = newRate;
                                        else if(tier.equalsIgnoreCase("mid")) TAX_MID = newRate;
                                        else if(tier.equalsIgnoreCase("high")) TAX_HIGH = newRate;
                                        context.getSource().sendMessage(Text.literal("§aUpdated " + tier + " tax to " + (val * 100) + "%"));
                                        return 1;
                                    })
                            )
                    )
            );

            dispatcher.register(CommandManager.literal("shoptrust")
                    .requires(source -> source.hasPermissionLevel(4))
                    .then(CommandManager.literal("add")
                            .then(CommandManager.argument("player", StringArgumentType.word())
                                    .executes(context -> {
                                        String player = StringArgumentType.getString(context, "player");
                                        TRUSTED_SELLERS.add(player.toLowerCase());
                                        saveConfig();
                                        context.getSource().sendMessage(Text.literal("§aAdded " + player + " to Trusted Sellers."));
                                        return 1;
                                    })
                            )
                    )
                    .then(CommandManager.literal("remove")
                            .then(CommandManager.argument("player", StringArgumentType.word())
                                    .executes(context -> {
                                        String player = StringArgumentType.getString(context, "player");
                                        TRUSTED_SELLERS.remove(player.toLowerCase());
                                        saveConfig();
                                        context.getSource().sendMessage(Text.literal("§cRemoved " + player + " from Trusted Sellers."));
                                        return 1;
                                    })
                            )
                    )
            );
        });

        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (world.isClient || hand != Hand.MAIN_HAND) return ActionResult.PASS;
            BlockPos pos = hitResult.getBlockPos();
            BlockEntity be = world.getBlockEntity(pos);

            if (be instanceof SignBlockEntity sign) {
                return handleShopInteract((ServerPlayerEntity) player, world, sign, pos);
            }
            return ActionResult.PASS;
        });
    }

    public static boolean isTrusted(String playerName) {
        return TRUSTED_SELLERS.contains(playerName.toLowerCase());
    }

    public static void logTransaction(String buyer, String seller, String item, int amount, BigDecimal total) {
        String date = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        String logLine = String.format("%s | Buyer: %s | Seller: %s | Item: %s x%d | Total: $%s",
                date, buyer, seller, item, amount, total.toString());

        try {
            if(!LOG_FILE.getParentFile().exists()) LOG_FILE.getParentFile().mkdirs();
            Files.write(LOG_FILE.toPath(), Collections.singletonList(logLine), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            e.printStackTrace();
        }

        if (SERVER_INSTANCE != null) {
            Optional<GameProfile> profile = SERVER_INSTANCE.getUserCache().findByName(seller);
            if (profile.isPresent()) {
                ServerPlayerEntity sellerPlayer = SERVER_INSTANCE.getPlayerManager().getPlayer(profile.get().getId());
                if (sellerPlayer != null && !MUTED_SELLERS.contains(sellerPlayer.getUuidAsString())) {
                    sellerPlayer.sendMessage(Text.literal("§a§l[Shop] §e" + buyer + " §7bought §b" + amount + "x " + item + " §7for §a$" + total), false);
                    sellerPlayer.playSound(SoundEvents.BLOCK_NOTE_BLOCK_BELL.value(), 1.0f, 1.0f);
                }
            }
        }
    }

    private void showHistory(ServerPlayerEntity player) {
        if (!LOG_FILE.exists()) {
            player.sendMessage(Text.literal("§cNo transaction history found."), false);
            return;
        }

        player.sendMessage(Text.literal("§e--- Recent Transactions ---"), false);
        String name = player.getName().getString();

        try {
            List<String> lines = Files.readAllLines(LOG_FILE.toPath());

            List<String> myHistory = lines.stream()
                    .filter(line -> line.contains("Buyer: " + name) || line.contains("Seller: " + name))
                    .collect(Collectors.toList());

            int start = Math.max(0, myHistory.size() - 8);
            for (int i = start; i < myHistory.size(); i++) {
                String entry = myHistory.get(i);

                String[] parts = entry.split("\\|");
                if (parts.length < 5) continue;

                String date = parts[0].trim();
                String itemInfo = parts[3].trim().replace("Item: ", "");
                String priceInfo = parts[4].trim().replace("Total: ", "");

                if (entry.contains("Buyer: " + name)) {
                    player.sendMessage(Text.literal("§c[BOUGHT] §7" + itemInfo + " §7for §c" + priceInfo + " §8(" + date + ")"), false);
                } else {
                    player.sendMessage(Text.literal("§a[SOLD] §7" + itemInfo + " §7for §a" + priceInfo + " §8(" + date + ")"), false);
                }
            }
        } catch (IOException e) {
            player.sendMessage(Text.literal("§cError reading logs."), false);
        }
    }

    private void loadConfig() {
        try {
            if (TRUSTED_FILE.exists()) {
                TRUSTED_SELLERS.clear();
                TRUSTED_SELLERS.addAll(Files.readAllLines(TRUSTED_FILE.toPath()));
            }
            if (MUTED_FILE.exists()) {
                MUTED_SELLERS.clear();
                MUTED_SELLERS.addAll(Files.readAllLines(MUTED_FILE.toPath()));
            }
        } catch (Exception e) { e.printStackTrace(); }
    }

    private void saveConfig() {
        try {
            if(!TRUSTED_FILE.getParentFile().exists()) TRUSTED_FILE.getParentFile().mkdirs();
            Files.write(TRUSTED_FILE.toPath(), TRUSTED_SELLERS);
            Files.write(MUTED_FILE.toPath(), MUTED_SELLERS);
        } catch (Exception e) { e.printStackTrace(); }
    }

    private ActionResult handleShopInteract(ServerPlayerEntity player, World world, SignBlockEntity sign, BlockPos signPos) {
        Text line1 = sign.getFrontText().getMessage(0, false);
        String header = line1.getString();

        if (!header.toLowerCase().contains("[shop]")) return ActionResult.PASS;

        BlockEntity chestBe = world.getBlockEntity(signPos.offset(sign.getCachedState().get(net.minecraft.block.WallSignBlock.FACING).getOpposite()));
        if (!(chestBe instanceof ChestBlockEntity)) chestBe = world.getBlockEntity(signPos.down());
        if (!(chestBe instanceof ChestBlockEntity chest)) return ActionResult.PASS;

        if (line1.getStyle().getColor() != net.minecraft.text.TextColor.fromFormatting(Formatting.GREEN)) {
            String signName = sign.getFrontText().getMessage(3, false).getString();
            String playerName = player.getName().getString();

            if (!signName.equalsIgnoreCase(playerName)) {
                player.sendMessage(Text.literal("§cSECURITY: You cannot create a shop for another player!"), false);
                return ActionResult.FAIL;
            }

            activateShopSign(sign, world, signPos);
            player.sendMessage(Text.literal("§aShop activated successfully!"), true);
            return ActionResult.SUCCESS;
        }

        BigDecimal price;
        String sellerName;
        try {
            String priceStr = sign.getFrontText().getMessage(1, false).getString().replace("$", "").trim();
            price = new BigDecimal(priceStr);
            sellerName = sign.getFrontText().getMessage(3, false).getString();
        } catch (Exception e) {
            player.sendMessage(Text.literal("§cInvalid Shop Sign!"), true);
            return ActionResult.FAIL;
        }

        ItemStack stockItem = chest.getStack(0);
        if (stockItem.isEmpty()) {
            player.sendMessage(Text.literal("§cShop is out of stock!"), true);
            return ActionResult.FAIL;
        }

        openShopGUI(player, stockItem.copy(), price, sellerName, chest);
        return ActionResult.SUCCESS;
    }

    private void activateShopSign(SignBlockEntity sign, World world, BlockPos pos) {
        SignText oldText = sign.getFrontText();
        SignText newText = oldText
                .withMessage(0, Text.literal("[Shop]").formatted(Formatting.GREEN, Formatting.BOLD))
                .withMessage(1, Text.literal(oldText.getMessage(1, false).getString()).formatted(Formatting.BLACK))
                .withMessage(2, Text.literal(oldText.getMessage(2, false).getString()).formatted(Formatting.BLACK))
                .withMessage(3, Text.literal(oldText.getMessage(3, false).getString()).formatted(Formatting.BLACK))
                .withGlowing(false);

        sign.setText(newText, true);
        sign.markDirty();
        world.updateListeners(pos, world.getBlockState(pos), world.getBlockState(pos), 3);
    }

    private void openShopGUI(ServerPlayerEntity player, ItemStack item, BigDecimal price, String sellerName, ChestBlockEntity chest) {
        NamedScreenHandlerFactory factory = new SimpleNamedScreenHandlerFactory(
                (syncId, inv, p) -> new ShopMenu(syncId, inv, item, price, sellerName, chest),
                Text.literal("Confirm Purchase")
        );
        player.openHandledScreen(factory);
    }
}