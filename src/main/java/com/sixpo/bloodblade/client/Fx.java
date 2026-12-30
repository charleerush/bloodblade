package com.sixpo.bloodblade.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.sixpo.bloodblade.BloodBlade;
import com.sixpo.bloodblade.Net;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BeaconRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.*;

/** World-space visual effects. Every shape is built from beacon-beam segments. */
@Mod.EventBusSubscriber(modid = BloodBlade.ID, value = Dist.CLIENT)
public class Fx {
    public record Anim(Net.Type type, int target, Vec3 a, Vec3 b, long start) {
        float age(float partial) { return Minecraft.getInstance().level.getGameTime() - start + partial; }
    }

    private static final Map<Integer, Anim> ANIMS = new HashMap<>();   // current pose per player
    private static final List<Anim> WAVES = new ArrayList<>();

    private static final float[] CRIMSON = {0.55f, 0.0f, 0.03f}, BRIGHT = {1f, 0.08f, 0.1f},
            PURPLE = {0.75f, 0.08f, 0.9f}, PINK = {1f, 0.45f, 1f};

    public static void receive(Net.Effect m) {
        if (Minecraft.getInstance().level == null) return;
        Anim anim = new Anim(m.type(), m.target(), m.a(), m.b(), Minecraft.getInstance().level.getGameTime());
        if (m.type() == Net.Type.WAVE) WAVES.add(anim);
        if (m.type() == Net.Type.STOP) ANIMS.remove(m.entity());
        else ANIMS.put(m.entity(), anim);
    }

    static Anim anim(int entity) { return ANIMS.get(entity); }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload e) {
        if (e.getLevel().isClientSide()) { ANIMS.clear(); WAVES.clear(); }
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || (ANIMS.isEmpty() && WAVES.isEmpty())) return;
        float partial = e.getPartialTick();
        PoseStack pose = e.getPoseStack();
        Vec3 cam = e.getCamera().getPosition();
        MultiBufferSource.BufferSource buf = mc.renderBuffers().bufferSource();
        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);

        ANIMS.forEach((id, a) -> {
            Entity user = mc.level.getEntity(id);
            if (user == null) return;
            float t = a.age(partial);
            Vec3 look = user.getViewVector(partial), eye = user.getEyePosition(partial);
            Vec3 hand = eye.add(look.scale(0.9)).add(0, -0.35, 0);
            switch (a.type()) {
                case WHIP -> { if (t < 20) whip(pose, buf, mc, a, hand, t, partial); }
                case SPIN -> ring(pose, buf, eye.add(look.scale(1.6)).add(0, -0.25, 0), look, 0.9, t * 0.9f, partial);
                case CHARGE -> {
                    float k = Mth.clamp(t / 30f, 0, 1);
                    ring(pose, buf, hand.add(look.scale(0.4)), look, 1.2 - k, t * 1.4f, partial);
                    segment(pose, buf, hand.add(look.scale(0.4)), hand.add(look.scale(0.4 + 0.5 * k)), BRIGHT, 0.2f * k, partial);
                }
                case BEAM -> {
                    Vec3 far = eye.add(look.scale(40));
                    HitResult hit = mc.level.clip(new ClipContext(eye, far, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, user));
                    Vec3 end = hit.getType() == HitResult.Type.MISS ? far : hit.getLocation();
                    Vec3 from = hand.add(look.scale(0.6));
                    float swell = Mth.clamp(t / 4f, 0, 1) * Mth.clamp((40 - t) / 6f, 0, 1);
                    float r = (0.45f + Mth.sin(t * 3) * 0.07f) * swell;
                    segment(pose, buf, from, end, CRIMSON, r, partial);
                    segment(pose, buf, from, end, BRIGHT, r * 0.45f, partial);
                    for (int n = 0; n < 4; n++) {      // rings of pressure travelling down the beam
                        double d = ((t * 1.8 + n * 10) % 40);
                        if (d < from.distanceTo(end)) ring(pose, buf, from.add(look.scale(d)), look, r * 2.2, t, partial);
                    }
                }
                default -> {}
            }
        });

        WAVES.removeIf(w -> w.age(partial) > 16);
        for (Anim w : WAVES) {
            float t = w.age(partial);
            Vec3 f = w.b(), side = side(f), centre = w.a().add(f.scale(t));
            double half = 1.5 + t * 0.15;
            Vec3 last = null;
            for (int n = 0; n <= 14; n++) {            // crescent bowed toward the direction of travel
                double u = n / 7.0 - 1;
                Vec3 p = centre.add(side.scale(u * half)).add(f.scale(-u * u * 1.6));
                float thick = (float) (0.22 * (1 - u * u) + 0.03) * (1 - t / 20);
                if (last != null) {
                    segment(pose, buf, last, p, PURPLE, thick, partial);
                    segment(pose, buf, last.subtract(f.scale(0.35)), p.subtract(f.scale(0.35)), PINK, thick * 0.35f, partial);
                }
                last = p;
            }
        }
        pose.popPose();
        buf.endBatch();
    }

    /** Lashes out in 3 ticks with a travelling wobble, then stays taut while it pulls. */
    private static void whip(PoseStack pose, MultiBufferSource buf, Minecraft mc, Anim a, Vec3 hand, float t, float partial) {
        Entity target = a.target() < 0 ? null : mc.level.getEntity(a.target());
        Vec3 end = target == null ? a.a() : target.getPosition(partial).add(0, target.getBbHeight() * 0.6, 0);
        Vec3 path = end.subtract(hand);
        float reach = Mth.clamp(t / 4f, 0, 1);
        if (target == null && t > 12) reach *= Mth.clamp((20 - t) / 8f, 0, 1);
        Vec3 side = side(path.normalize()), last = hand;
        double wobble = 0.8 * Math.max(0.1, 1 - t / 8);
        for (int n = 1; n <= 20; n++) {
            double u = n / 20.0;
            double bend = Math.sin(u * Math.PI);
            Vec3 p = hand.add(path.scale(u * reach))
                    .add(side.scale(Math.sin(u * 14 - t * 2.5) * wobble * bend))
                    .add(0, Math.cos(u * 11 - t * 2) * wobble * 0.5 * bend, 0);
            float meat = 0.07f + 0.035f * Mth.sin((float) u * 40 - t * 3);   // pulsing lumps
            segment(pose, buf, last, p, n % 3 == 0 ? BRIGHT : CRIMSON, meat, partial);
            last = p;
        }
        for (int c = -1; c <= 1; c += 2) {             // barbed hook at the tip
            Vec3 barb = last.add(side.scale(c * 0.45)).subtract(path.normalize().scale(0.45));
            segment(pose, buf, last, barb, BRIGHT, 0.07f, partial);
        }
    }

    private static void ring(PoseStack pose, MultiBufferSource buf, Vec3 centre, Vec3 normal, double r, float spin, float partial) {
        Vec3 x = side(normal), y = normal.cross(x).normalize();
        for (int blade = 0; blade < 3; blade++) {
            Vec3 last = null;
            for (int n = 0; n <= 5; n++) {
                double ang = spin + blade * Math.PI * 2 / 3 + n * 0.26;
                Vec3 p = centre.add(x.scale(Math.cos(ang) * r)).add(y.scale(Math.sin(ang) * r));
                if (last != null) segment(pose, buf, last, p, blade == 0 ? PURPLE : BRIGHT, 0.008f + n * 0.007f, partial);
                last = p;
            }
        }
    }

    private static Vec3 side(Vec3 forward) {
        Vec3 s = forward.cross(new Vec3(0, 1, 0));
        return s.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : s.normalize();
    }

    private static void segment(PoseStack pose, MultiBufferSource buf, Vec3 from, Vec3 to, float[] color, float radius, float partial) {
        Vec3 d = to.subtract(from);
        double len = d.length();
        if (len < 0.01 || radius <= 0) return;
        pose.pushPose();
        pose.translate(from.x, from.y, from.z);
        pose.mulPose(Axis.YP.rotation((float) Math.atan2(d.x, d.z)));
        pose.mulPose(Axis.XP.rotation((float) Math.acos(Mth.clamp(d.y / len, -1, 1))));
        pose.scale(1, (float) len, 1);
        pose.translate(-0.5, 0, -0.5);                  // the beacon renderer re-centres by +0.5
        BeaconRenderer.renderBeaconBeam(pose, buf, BeaconRenderer.BEAM_LOCATION, partial, 1f,
                Minecraft.getInstance().level.getGameTime(), 0, 1, color, radius, radius * 1.6f);
        pose.popPose();
    }
}
