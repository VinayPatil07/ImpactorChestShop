package net.impactdev.chestshop;

import com.mojang.authlib.GameProfile;
import net.impactdev.impactor.api.Impactor;
import net.impactdev.impactor.api.economy.EconomyService;
import net.impactdev.impactor.api.economy.accounts.Account;
import net.impactdev.impactor.api.economy.transactions.EconomyTransaction;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public class ShopMenu extends GenericContainerScreenHandler {
    private final BigDecimal price;
    private final String sellerName;
    private final ChestBlockEntity shopChest;
    private final ItemStack saleItem;
    private final boolean isTrusted;

    public ShopMenu(int syncId, PlayerInventory playerInventory, ItemStack item, BigDecimal price, String sellerName, ChestBlockEntity chest) {
        super(ScreenHandlerType.GENERIC_9X3, syncId, playerInventory, new SimpleInventory(27), 3);
        this.price = price;
        this.sellerName = sellerName;
        this.shopChest = chest;
        this.saleItem = item.copy();
        this.isTrusted = ShopMod.isTrusted(sellerName);
        setupGui();
    }

    private void setupGui() {
        BigDecimal taxRate;
        if (isTrusted) {
            taxRate = BigDecimal.valueOf(0.02);
        } else {
            taxRate = (price.doubleValue() < 500) ? ShopMod.TAX_LOW : (price.doubleValue() >= 5000 ? ShopMod.TAX_HIGH : ShopMod.TAX_MID);
        }
        BigDecimal taxAmt = price.multiply(taxRate);

        ItemStack buy1 = new ItemStack(Items.EMERALD);
        buy1.set(DataComponentTypes.CUSTOM_NAME, Text.literal("§a§lBuy 1"));
        setLore(buy1, "§7Cost: §a$" + price);
        getInventory().setStack(10, buy1);

        ItemStack display = saleItem.copy();
        display.setCount(1);
        display.set(DataComponentTypes.CUSTOM_NAME, Text.empty().append(saleItem.getName()).formatted(Formatting.AQUA).formatted(Formatting.BOLD));

        List<String> loreLines = new ArrayList<>();
        loreLines.add("§7Seller: §f" + sellerName);
        if (isTrusted) loreLines.add("§6§l★ TRUSTED SELLER ★");
        loreLines.add("§7Price: §a$" + price);
        loreLines.add(" ");
        loreLines.add("§eTax Details (Seller Pays):");
        loreLines.add("§7Rate: " + (isTrusted ? "§6" : "§c") + (taxRate.doubleValue() * 100) + "%");
        loreLines.add("§7Tax Amount: §c$" + taxAmt);

        setLore(display, loreLines.toArray(new String[0]));
        getInventory().setStack(13, display);

        ItemStack buyStack = new ItemStack(Items.EMERALD_BLOCK);
        buyStack.set(DataComponentTypes.CUSTOM_NAME, Text.literal("§a§lBuy Stack (64)"));
        setLore(buyStack, "§7Cost: §a$" + price.multiply(BigDecimal.valueOf(64)));
        getInventory().setStack(16, buyStack);

        ItemStack filler = new ItemStack(Items.GRAY_STAINED_GLASS_PANE);
        filler.set(DataComponentTypes.CUSTOM_NAME, Text.literal(" "));
        for(int i=0; i<27; i++) {
            if(getInventory().getStack(i).isEmpty()) getInventory().setStack(i, filler);
        }
    }

    private void setLore(ItemStack stack, String... lines) {
        List<Text> loreList = new ArrayList<>();
        for(String line : lines) loreList.add(Text.literal(line));
        net.minecraft.component.type.LoreComponent loreComp = new net.minecraft.component.type.LoreComponent(loreList);
        stack.set(DataComponentTypes.LORE, loreComp);
    }

    @Override
    public void onSlotClick(int slotIndex, int button, SlotActionType actionType, PlayerEntity player) {
        if (slotIndex >= 0 && slotIndex < 27) {
            if (player instanceof ServerPlayerEntity serverPlayer) {
                if (slotIndex == 10) {
                    executeTransaction(serverPlayer, price, 1, sellerName, shopChest, saleItem);
                    serverPlayer.closeHandledScreen();
                } else if (slotIndex == 16) {
                    executeTransaction(serverPlayer, price, 64, sellerName, shopChest, saleItem);
                    serverPlayer.closeHandledScreen();
                }
            }
            return;
        }
        super.onSlotClick(slotIndex, button, actionType, player);
    }

    public void executeTransaction(ServerPlayerEntity player, BigDecimal price, int amount, String sellerName, ChestBlockEntity chest, ItemStack itemType) {
        if (itemType.isEmpty()) {
            player.sendMessage(Text.literal("§cError: Item is invalid/empty."), false);
            return;
        }

        int stockAvailable = 0;
        for(int i=0; i<chest.size(); i++) {
            ItemStack s = chest.getStack(i);
            if(ItemStack.areItemsAndComponentsEqual(s, itemType)) {
                stockAvailable += s.getCount();
            }
        }

        if (stockAvailable < amount) {
            player.sendMessage(Text.literal("§cShop is out of stock! Only " + stockAvailable + " available."), false);
            return;
        }

        BigDecimal totalCost = price.multiply(BigDecimal.valueOf(amount));

        try {
            EconomyService service = Impactor.instance().services().provide(EconomyService.class);
            Account buyerAccount = service.account(player.getUuid()).get();

            if (buyerAccount.balance().compareTo(totalCost) < 0) {
                player.sendMessage(Text.literal("§cInsufficient Funds! Need $" + totalCost), false);
                return;
            }

            UUID sellerUUID = null;
            if (ShopMod.SERVER_INSTANCE != null) {
                Optional<GameProfile> profile = ShopMod.SERVER_INSTANCE.getUserCache().findByName(sellerName);
                if (profile.isPresent()) sellerUUID = profile.get().getId();
            }
            if (sellerUUID == null) {
                player.sendMessage(Text.literal("§cError: Could not find seller account."), false);
                return;
            }

            EconomyTransaction txWithdraw = buyerAccount.withdraw(totalCost);
            if (!txWithdraw.successful()) {
                player.sendMessage(Text.literal("§cTransaction Failed."), false);
                return;
            }

            BigDecimal taxRate;
            if (ShopMod.isTrusted(sellerName)) {
                taxRate = BigDecimal.valueOf(0.02);
            } else {
                taxRate = (price.doubleValue() < 500) ? ShopMod.TAX_LOW : (price.doubleValue() >= 5000 ? ShopMod.TAX_HIGH : ShopMod.TAX_MID);
            }

            BigDecimal taxAmount = totalCost.multiply(taxRate);
            BigDecimal sellerProfit = totalCost.subtract(taxAmount);

            Account sellerAccount = service.account(sellerUUID).get();
            sellerAccount.deposit(sellerProfit);

            ItemStack toGive = itemType.copy();
            toGive.setCount(amount);
            player.getInventory().offerOrDrop(toGive);

            int remainingToRemove = amount;
            for(int i=0; i<chest.size(); i++) {
                ItemStack slot = chest.getStack(i);

                if(ItemStack.areItemsAndComponentsEqual(slot, itemType)) {
                    int take = Math.min(slot.getCount(), remainingToRemove);
                    slot.decrement(take);
                    remainingToRemove -= take;
                    if(remainingToRemove <= 0) break;
                }
            }

            player.sendMessage(Text.literal("§aPurchased " + amount + " items for $" + totalCost), false);
            ShopMod.logTransaction(player.getName().getString(), sellerName, itemType.getName().getString(), amount, totalCost);

        } catch (Exception e) {
            e.printStackTrace();
            player.sendMessage(Text.literal("§cError processing transaction."), false);
        }
    }
}