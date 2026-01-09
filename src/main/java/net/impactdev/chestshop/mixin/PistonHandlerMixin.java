package net.impactdev.chestshop.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.WallSignBlock;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.SignBlockEntity;
import net.minecraft.block.piston.PistonHandler;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Mixin(PistonHandler.class)
public abstract class PistonHandlerMixin {

    @Shadow @Final private World world;
    @Shadow @Final private List<BlockPos> movedBlocks;
    @Shadow @Final private List<BlockPos> brokenBlocks;

    // prevents pistons from moving or breaking shop components
    @Inject(method = "calculatePush", at = @At("RETURN"), cancellable = true)
    private void onCalculatePush(CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValue()) return;

        for (BlockPos pos : this.movedBlocks) {
            if (isShopBlock(pos)) {
                cir.setReturnValue(false);
                return;
            }
        }

        for (BlockPos pos : this.brokenBlocks) {
            if (isShopBlock(pos)) {
                cir.setReturnValue(false);
                return;
            }
        }
    }

    @Unique
    private boolean isShopBlock(BlockPos pos) {
        BlockState state = this.world.getBlockState(pos);
        BlockEntity be = this.world.getBlockEntity(pos);

        if (be instanceof SignBlockEntity sign) {
            Text line1 = sign.getFrontText().getMessage(0, false);
            if (line1.getString().toLowerCase().contains("[shop]")) {
                return line1.getStyle().getColor() == net.minecraft.text.TextColor.fromFormatting(Formatting.GREEN);
            }
        }

        if (state.getBlock() instanceof ChestBlock) {
            return hasAttachedShopSign(pos);
        }

        return false;
    }

    @Unique
    private boolean hasAttachedShopSign(BlockPos chestPos) {
        BlockPos[] neighbors = {
                chestPos.north(), chestPos.south(), chestPos.east(), chestPos.west(), chestPos.up()
        };

        for (BlockPos neighbor : neighbors) {
            BlockState s = this.world.getBlockState(neighbor);
            if (s.getBlock() instanceof WallSignBlock) {
                BlockEntity be = this.world.getBlockEntity(neighbor);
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