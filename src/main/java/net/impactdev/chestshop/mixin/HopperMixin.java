package net.impactdev.chestshop.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.block.WallSignBlock;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.block.entity.HopperBlockEntity;
import net.minecraft.block.entity.SignBlockEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(HopperBlockEntity.class)
public class HopperMixin {

    // stops hoppers from stealing shop items
    @Inject(method = "transfer(Lnet/minecraft/inventory/Inventory;Lnet/minecraft/inventory/Inventory;Lnet/minecraft/item/ItemStack;ILnet/minecraft/util/math/Direction;)Lnet/minecraft/item/ItemStack;", at = @At("HEAD"), cancellable = true)
    private static void onTransfer(Inventory from, Inventory to, ItemStack stack, int slot, Direction side, CallbackInfoReturnable<ItemStack> cir) {
        if (isShopInventory(from)) {
            cir.setReturnValue(stack);
        }

        else if (isShopInventory(to)) {
            cir.setReturnValue(stack);
        }
    }

    @Unique
    private static boolean isShopInventory(Inventory inv) {
        if (inv instanceof ChestBlockEntity chest) {
            return isShopChest(chest.getPos(), chest.getWorld());
        }
        return false;
    }

    @Unique
    private static boolean isShopChest(BlockPos pos, World world) {
        if (world == null) return false;

        BlockPos[] neighbors = {
                pos.north(), pos.south(), pos.east(), pos.west(), pos.up()
        };

        for (BlockPos neighbor : neighbors) {
            BlockState s = world.getBlockState(neighbor);
            if (s.getBlock() instanceof WallSignBlock) {
                BlockEntity be = world.getBlockEntity(neighbor);
                if (be instanceof SignBlockEntity sign) {
                    Text line1 = sign.getFrontText().getMessage(0, false);
                    if (line1.getString().toLowerCase().contains("[shop]") &&
                            line1.getStyle().getColor() == net.minecraft.text.TextColor.fromFormatting(Formatting.GREEN)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}