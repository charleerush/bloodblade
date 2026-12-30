package com.sixpo.bloodblade;

import com.sixpo.bloodblade.client.ClientHooks;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;

import java.util.List;
import java.util.function.Consumer;

public class BloodBladeItem extends SwordItem {
    public static final int CRIMSON = 0, BLIGHT = 1;

    public BloodBladeItem() {
        super(Tiers.NETHERITE, 5, -2.4f, new Item.Properties().fireResistant().rarity(Rarity.EPIC));
    }

    public static int side(ItemStack s) { return s.hasTag() ? s.getTag().getInt("Side") : CRIMSON; }
    public static boolean fused(ItemStack s) { return s.hasTag() && s.getTag().getBoolean("Fused"); }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (hand != InteractionHand.MAIN_HAND) return InteractionResultHolder.pass(stack);
        if (player instanceof ServerPlayer sp && !Abilities.busy(sp)) {
            if (side(stack) == CRIMSON) Abilities.whip(sp);
            else Abilities.wave(sp);
        }
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public boolean onEntitySwing(ItemStack stack, LivingEntity entity) {
        if (!entity.level().isClientSide && !entity.swinging) {
            entity.level().playSound(null, entity.blockPosition(), BloodBlade.SWING.get(), SoundSource.PLAYERS,
                    0.7f, side(stack) == CRIMSON ? 0.8f : 1.2f);
        }
        return false;
    }

    /** Clears a stuck fused look after a logout, death or slot change. */
    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity entity, int slot, boolean selected) {
        if (!level.isClientSide && fused(stack) && entity instanceof ServerPlayer sp
                && (!selected || !Abilities.fusing(sp))) {
            stack.getTag().remove("Fused");
        }
    }

    @Override
    public boolean shouldCauseReequipAnimation(ItemStack from, ItemStack to, boolean slotChanged) {
        return slotChanged || !from.is(to.getItem());
    }

    @Override
    public void appendHoverText(ItemStack s, Level level, List<Component> tips, TooltipFlag flag) {
        tips.add(side(s) == CRIMSON
                ? Component.translatable("tooltip.bloodblade.crimson").withStyle(ChatFormatting.RED)
                : Component.translatable("tooltip.bloodblade.blight").withStyle(ChatFormatting.LIGHT_PURPLE));
        tips.add(Component.translatable("tooltip.bloodblade.spin", Component.keybind("key.bloodblade.spin"))
                .withStyle(ChatFormatting.GRAY));
    }

    @Override
    public void initializeClient(Consumer<IClientItemExtensions> consumer) {
        consumer.accept(ClientHooks.extensions());
    }
}
