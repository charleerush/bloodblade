package com.sixpo.bloodblade.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.sixpo.bloodblade.*;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.lwjgl.glfw.GLFW;

public class ClientHooks {
    static final KeyMapping SPIN_KEY = new KeyMapping("key.bloodblade.spin",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R, "key.categories.bloodblade");

    @Mod.EventBusSubscriber(modid = BloodBlade.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static class Setup {
        @SubscribeEvent
        public static void keys(RegisterKeyMappingsEvent e) { e.register(SPIN_KEY); }

        @SubscribeEvent
        public static void setup(FMLClientSetupEvent e) {
            // 0-7 crimson, 8-15 blight, 16-23 fused; 8 frames of writhing each
            e.enqueueWork(() -> ItemProperties.register(BloodBlade.BLADE.get(), BloodBlade.rl("variant"),
                    (stack, level, entity, seed) -> {
                        int side = BloodBladeItem.fused(stack) ? 2 : BloodBladeItem.side(stack);
                        long frame = (System.currentTimeMillis() / 110) % 8;
                        return (side * 8 + frame) / 32f;
                    }));
        }
    }

    @Mod.EventBusSubscriber(modid = BloodBlade.ID, value = Dist.CLIENT)
    public static class Input {
        private static boolean wasDown;

        @SubscribeEvent
        public static void tick(TickEvent.ClientTickEvent e) {
            if (e.phase != TickEvent.Phase.END) return;
            Minecraft mc = Minecraft.getInstance();
            boolean down = mc.player != null && mc.screen == null && SPIN_KEY.isDown()
                    && mc.player.getMainHandItem().is(BloodBlade.BLADE.get());
            if (down != wasDown && mc.player != null) Net.CHANNEL.sendToServer(new Net.Key(down));
            wasDown = down;
        }
    }

    public static IClientItemExtensions extensions() {
        return new IClientItemExtensions() {
            @Override
            public boolean applyForgeHandTransform(PoseStack pose, LocalPlayer player, HumanoidArm arm,
                    ItemStack stack, float partial, float equip, float swing) {
                int i = arm == HumanoidArm.RIGHT ? 1 : -1;
                pose.translate(i * 0.56f, -0.52f - equip * 0.6f, -0.72f);
                if (arm != player.getMainArm()) return true;

                Fx.Anim a = Fx.anim(player.getId());
                float t = a == null ? 0 : a.age(partial);
                Net.Type type = a == null ? Net.Type.STOP : a.type();

                if (type == Net.Type.SPIN) {                      // buzzsaw facing the camera
                    pose.translate(-i * 0.3f, 0.12f, -0.25f);
                    around(pose, i, Axis.ZP.rotationDegrees(-i * t * 72), Axis.YP.rotationDegrees(i * 90));
                } else if (type == Net.Type.CHARGE) {             // raise, centre and shudder
                    float k = Mth.clamp(t / 10f, 0, 1);
                    pose.translate(-i * 0.45f * k + Mth.sin(t * 9) * 0.012f, 0.18f * k, -0.15f * k);
                    around(pose, i, Axis.XP.rotationDegrees(-25 * k));
                } else if (type == Net.Type.BEAM) {               // thrust forward with recoil
                    pose.translate(-i * 0.45f + Mth.sin(t * 11) * 0.015f, 0.05f, -0.2f + Mth.sin(t * 7) * 0.02f);
                    around(pose, i, Axis.XP.rotationDegrees(-70));
                } else if (type == Net.Type.FLIP && t < 8) {      // end-over-end swap
                    float k = 1 - (float) Math.pow(1 - t / 8f, 3);
                    pose.translate(0, Mth.sin(k * Mth.PI) * 0.12f, 0);
                    around(pose, i, Axis.XP.rotationDegrees(180 * (1 - k)));
                } else if (type == Net.Type.WHIP && t < 14) {     // wind back, then snap out
                    float back = t < 3 ? t / 3f : 0, out = t < 3 ? 0 : Mth.sin((t - 3) / 11f * Mth.PI);
                    pose.translate(-i * 0.2f * out, 0.15f * back, 0.2f * back - 0.45f * out);
                    around(pose, i, Axis.XP.rotationDegrees(40 * back - 75 * out));
                } else if (type == Net.Type.WAVE && t < 12) {     // wide horizontal sweep
                    float s = Mth.sin(t / 12f * Mth.PI);
                    pose.translate(i * (0.3f - t / 12f * 1.1f) * s, 0.1f * s, -0.2f * s);
                    around(pose, i, Axis.YP.rotationDegrees(i * (-50 + t * 11) * s), Axis.ZP.rotationDegrees(i * 70 * s));
                } else if (swing > 0) {
                    float s = Mth.sin(Mth.sqrt(swing) * Mth.PI);
                    if (BloodBladeItem.side(stack) == BloodBladeItem.CRIMSON) {   // heavy diagonal chop
                        pose.translate(-i * 0.35f * s, 0.25f * Mth.sin(swing * Mth.TWO_PI), -0.2f * s);
                        around(pose, i, Axis.ZP.rotationDegrees(i * 25 * s), Axis.XP.rotationDegrees(-95 * s));
                    } else {                                                      // flat slash
                        pose.translate(i * (0.25f - swing * 0.9f) * s, 0.08f * s, -0.15f * s);
                        around(pose, i, Axis.YP.rotationDegrees(i * 45 * s), Axis.ZP.rotationDegrees(i * 80 * s),
                                Axis.XP.rotationDegrees(-35 * s));
                    }
                }
                return true;
            }

            @Override
            public HumanoidModel.ArmPose getArmPose(LivingEntity entity, InteractionHand hand, ItemStack stack) {
                Fx.Anim a = Fx.anim(entity.getId());
                if (hand != InteractionHand.MAIN_HAND || a == null) return null;
                boolean active = switch (a.type()) {
                    case SPIN, CHARGE, BEAM -> true;
                    case WHIP, WAVE -> a.age(0) < 12;
                    default -> false;
                };
                return active ? Poses.CUSTOM : null;
            }
        };
    }

    /** Rotates about the point where the blade sits in the first-person view. */
    private static void around(PoseStack pose, int i, org.joml.Quaternionf... turns) {
        pose.translate(i * 0.07f, 0.2f, 0.07f);
        for (org.joml.Quaternionf q : turns) pose.mulPose(q);
        pose.translate(-i * 0.07f, -0.2f, -0.07f);
    }

    private static class Poses {
        static final HumanoidModel.ArmPose CUSTOM = HumanoidModel.ArmPose.create("BLOODBLADE", false,
                (model, entity, arm) -> {
                    Fx.Anim a = Fx.anim(entity.getId());
                    if (a == null) return;
                    ModelPart part = arm == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
                    int i = arm == HumanoidArm.RIGHT ? 1 : -1;
                    float t = a.age(Minecraft.getInstance().getFrameTime());
                    float aim = model.head.xRot - Mth.HALF_PI;
                    switch (a.type()) {
                        case SPIN -> { part.xRot = aim + Mth.sin(t * 1.3f) * 0.25f; part.zRot = Mth.cos(t * 1.3f) * 0.25f; }
                        case CHARGE -> { part.xRot = aim - 0.4f + Mth.sin(t * 8) * 0.05f; part.yRot = -i * 0.3f; }
                        case BEAM -> { part.xRot = aim; part.yRot = model.head.yRot - i * 0.1f; }
                        case WHIP -> part.xRot = t < 3 ? -2.8f : aim;
                        case WAVE -> { part.xRot = -1.5f; part.yRot = i * (1.3f - t * 0.22f); }
                        default -> {}
                    }
                });
    }
}
