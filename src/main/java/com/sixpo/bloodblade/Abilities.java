package com.sixpo.bloodblade;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;

import java.util.*;

/** All server-side combat logic. Tune the numbers here. */
@Mod.EventBusSubscriber(modid = BloodBlade.ID)
public class Abilities {
    static final int TAP_TICKS = 6;
    static final double WHIP_RANGE = 24;   static final float WHIP_DAMAGE = 8, WHIP_HEAL = 4;
    static final int WHIP_COOLDOWN = 30;
    static final float WAVE_DAMAGE = 9;    static final int WAVE_COOLDOWN = 25, WAVE_LIFE = 16;
    static final float SAW_DAMAGE = 3;     static final double SAW_REACH = 3.5;
    static final float FUSE_CHANCE = 0.15f;              // rolled once per second of spinning
    static final float BEAM_DAMAGE = 8;    static final double BEAM_RANGE = 40, BEAM_RADIUS = 1.6;
    static final int CHARGE_TICKS = 30, BEAM_TICKS = 40, BEAM_COOLDOWN = 400;

    private static final ParticleOptions BLOOD = new DustParticleOptions(new Vector3f(0.55f, 0f, 0.02f), 1.6f);
    private static final ParticleOptions BLIGHT = new DustParticleOptions(new Vector3f(0.75f, 0.1f, 0.85f), 1.6f);

    private enum Mode { HELD, SAW, CHARGE, BEAM }
    private static class Spin { Mode mode = Mode.HELD; int ticks; }
    private static class Whip { LivingEntity target; Vec3 point; int ticks; }
    private static class Wave { Vec3 pos, dir; int ticks; final Set<Integer> hit = new HashSet<>(); }

    private static final Map<UUID, Spin> SPINS = new HashMap<>();
    private static final Map<UUID, Whip> WHIPS = new HashMap<>();
    private static final Map<UUID, List<Wave>> WAVES = new HashMap<>();
    private static final Map<UUID, Long> BEAM_READY = new HashMap<>();

    static boolean busy(ServerPlayer p) { return SPINS.containsKey(p.getUUID()); }

    static boolean fusing(ServerPlayer p) {
        Spin s = SPINS.get(p.getUUID());
        return s != null && (s.mode == Mode.CHARGE || s.mode == Mode.BEAM);
    }

    private static boolean holding(ServerPlayer p) { return p.getMainHandItem().is(BloodBlade.BLADE.get()); }

    static void key(ServerPlayer p, boolean down) {
        Spin s = SPINS.get(p.getUUID());
        if (down) {
            if (s == null && holding(p) && !p.isSpectator()) SPINS.put(p.getUUID(), new Spin());
            return;
        }
        if (s == null || fusing(p)) return;     // a fusion cannot be cancelled by letting go
        SPINS.remove(p.getUUID());
        if (s.mode == Mode.HELD && holding(p)) {
            ItemStack stack = p.getMainHandItem();
            stack.getOrCreateTag().putInt("Side", 1 - BloodBladeItem.side(stack));
            sound(p, BloodBlade.FLIP.get(), 1f);
            Net.send(p, Net.Type.FLIP);
        } else {
            Net.send(p, Net.Type.STOP);
        }
    }

    static void whip(ServerPlayer p) {
        if (p.getCooldowns().isOnCooldown(BloodBlade.BLADE.get())) return;
        Vec3 eye = p.getEyePosition(), end = eye.add(p.getLookAngle().scale(WHIP_RANGE));
        HitResult block = p.level().clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        Vec3 stop = block.getType() == HitResult.Type.MISS ? end : block.getLocation();
        EntityHitResult hit = ProjectileUtil.getEntityHitResult(p.level(), p, eye, stop,
                new AABB(eye, stop).inflate(1), e -> e instanceof LivingEntity l && canHit(p, l), 0.4f);

        Whip w = new Whip();
        if (hit != null) w.target = (LivingEntity) hit.getEntity();
        else if (block.getType() != HitResult.Type.MISS) w.point = stop;
        sound(p, BloodBlade.WHIP_THROW.get(), 1f);
        p.getCooldowns().addCooldown(BloodBlade.BLADE.get(), WHIP_COOLDOWN);
        Net.send(p, Net.Type.WHIP, w.target == null ? -1 : w.target.getId(), stop, Vec3.ZERO);
        if (w.target != null || w.point != null) WHIPS.put(p.getUUID(), w);
    }

    static void wave(ServerPlayer p) {
        if (p.getCooldowns().isOnCooldown(BloodBlade.BLADE.get())) return;
        Wave w = new Wave();
        w.dir = p.getLookAngle();
        w.pos = p.getEyePosition().add(0, -0.4, 0);
        WAVES.computeIfAbsent(p.getUUID(), k -> new ArrayList<>()).add(w);
        p.getCooldowns().addCooldown(BloodBlade.BLADE.get(), WAVE_COOLDOWN);
        p.swing(net.minecraft.world.InteractionHand.MAIN_HAND, true);
        sound(p, BloodBlade.WAVE.get(), 1f);
        Net.send(p, Net.Type.WAVE, -1, w.pos, w.dir);
    }

    @SubscribeEvent
    public static void tick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        if (!p.isAlive()) { forget(p); return; }
        tickSpin(p);
        tickWhip(p);
        tickWaves(p);
    }

    @SubscribeEvent
    public static void logout(net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) forget(p);
    }

    private static void forget(ServerPlayer p) {
        SPINS.remove(p.getUUID());
        WHIPS.remove(p.getUUID());
        WAVES.remove(p.getUUID());
    }

    private static void tickSpin(ServerPlayer p) {
        Spin s = SPINS.get(p.getUUID());
        if (s == null) return;
        if (!holding(p)) {
            SPINS.remove(p.getUUID());
            Net.send(p, Net.Type.STOP);
            return;
        }
        s.ticks++;
        ServerLevel level = p.serverLevel();
        switch (s.mode) {
            case HELD -> {
                if (s.ticks >= TAP_TICKS) {
                    s.mode = Mode.SAW;
                    s.ticks = 0;
                    Net.send(p, Net.Type.SPIN);
                }
            }
            case SAW -> {
                if (s.ticks % 5 == 1) sound(p, BloodBlade.SAW.get(), 0.95f + p.getRandom().nextFloat() * 0.1f);
                if (s.ticks % 4 == 0) {
                    Vec3 look = p.getLookAngle();
                    for (LivingEntity t : level.getEntitiesOfClass(LivingEntity.class,
                            p.getBoundingBox().inflate(SAW_REACH), t -> canHit(p, t))) {
                        Vec3 to = t.getBoundingBox().getCenter().subtract(p.getEyePosition());
                        if (to.length() <= SAW_REACH + t.getBbWidth() / 2 && to.normalize().dot(look) > 0.4
                                && p.hasLineOfSight(t)) {
                            t.invulnerableTime = 0;
                            t.hurt(p.damageSources().playerAttack(p), SAW_DAMAGE);
                            burst(level, BLOOD, t.getBoundingBox().getCenter(), 8, 0.25);
                        }
                    }
                }
                if (s.ticks % 20 == 0 && level.getGameTime() >= BEAM_READY.getOrDefault(p.getUUID(), 0L)
                        && p.getRandom().nextFloat() < FUSE_CHANCE) {
                    s.mode = Mode.CHARGE;
                    s.ticks = 0;
                    p.getMainHandItem().getOrCreateTag().putBoolean("Fused", true);
                    sound(p, BloodBlade.CHARGE.get(), 1f);
                    Net.send(p, Net.Type.CHARGE);
                }
            }
            case CHARGE -> {
                slow(p);
                Vec3 core = muzzle(p);
                for (int i = 0; i < 6; i++) {
                    Vec3 from = core.add(rand(p, 2), rand(p, 2), rand(p, 2));
                    burst(level, i % 2 == 0 ? BLOOD : BLIGHT, from.lerp(core, s.ticks / (double) CHARGE_TICKS), 1, 0.02);
                }
                if (s.ticks >= CHARGE_TICKS) {
                    s.mode = Mode.BEAM;
                    s.ticks = 0;
                    sound(p, BloodBlade.BEAM.get(), 1f);
                    Net.send(p, Net.Type.BEAM);
                }
            }
            case BEAM -> {
                slow(p);
                beam(p, level, s.ticks);
                if (s.ticks >= BEAM_TICKS) {
                    SPINS.remove(p.getUUID());
                    BEAM_READY.put(p.getUUID(), level.getGameTime() + BEAM_COOLDOWN);
                    p.getMainHandItem().getOrCreateTag().remove("Fused");
                    Net.send(p, Net.Type.STOP);
                }
            }
        }
    }

    private static void beam(ServerPlayer p, ServerLevel level, int ticks) {
        Vec3 from = p.getEyePosition(), far = from.add(p.getLookAngle().scale(BEAM_RANGE));
        HitResult block = level.clip(new ClipContext(from, far, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        Vec3 to = block.getType() == HitResult.Type.MISS ? far : block.getLocation();
        burst(level, BLOOD, to, 12, 0.6);
        if (ticks % 5 != 1) return;
        for (LivingEntity t : level.getEntitiesOfClass(LivingEntity.class,
                new AABB(from, to).inflate(BEAM_RADIUS), t -> canHit(p, t))) {
            AABB box = t.getBoundingBox().inflate(BEAM_RADIUS);
            if (box.contains(from) || box.clip(from, to).isPresent()) {
                t.invulnerableTime = 0;
                t.hurt(p.damageSources().playerAttack(p), BEAM_DAMAGE);
            }
        }
    }

    private static void tickWhip(ServerPlayer p) {
        Whip w = WHIPS.get(p.getUUID());
        if (w == null) return;
        w.ticks++;
        if (!holding(p) || w.ticks > 24 || (w.target != null && (w.target.level() != p.level()
                || (!w.target.isAlive() && w.ticks < 5)))) {
            WHIPS.remove(p.getUUID());
            return;
        }
        if (w.ticks < 4) return;                       // the lash is still travelling
        if (w.ticks == 4) {
            sound(p, BloodBlade.WHIP_HIT.get(), 1f);
            if (w.target != null && w.target.hurt(p.damageSources().playerAttack(p), WHIP_DAMAGE)) {
                p.heal(WHIP_HEAL);
                burst(p.serverLevel(), BLOOD, w.target.getBoundingBox().getCenter(), 30, 0.4);
                burst(p.serverLevel(), ParticleTypes.HEART, p.position().add(0, 1.8, 0), 3, 0.3);
            }
        }
        boolean heavy = w.target != null && w.target.getMaxHealth() > 100;
        if (w.target != null && !heavy) {              // drag the victim in
            Vec3 d = p.position().subtract(w.target.position());
            if (d.length() < 2.5 || !w.target.isAlive()) { WHIPS.remove(p.getUUID()); return; }
            w.target.setDeltaMovement(d.normalize().scale(0.9).add(0, 0.12, 0));
            w.target.hurtMarked = true;
        } else {                                       // zip to a block or a boss
            Vec3 goal = heavy ? w.target.position() : w.point;
            Vec3 d = goal.subtract(p.position());
            if (d.length() < 2.5) { WHIPS.remove(p.getUUID()); return; }
            p.setDeltaMovement(d.normalize().scale(1.1));
            p.hurtMarked = true;
            p.fallDistance = 0;
        }
    }

    private static void tickWaves(ServerPlayer p) {
        List<Wave> waves = WAVES.get(p.getUUID());
        if (waves == null) return;
        ServerLevel level = p.serverLevel();
        for (Iterator<Wave> it = waves.iterator(); it.hasNext(); ) {
            Wave w = it.next();
            w.ticks++;
            Vec3 next = w.pos.add(w.dir);              // 1 block per tick, matches the client visual
            boolean wall = level.clip(new ClipContext(w.pos, next, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, p)).getType() != HitResult.Type.MISS;
            w.pos = next;
            double half = 1.5 + w.ticks * 0.15;
            for (LivingEntity t : level.getEntitiesOfClass(LivingEntity.class,
                    new AABB(next, next).inflate(half, 1.2, half), t -> canHit(p, t))) {
                if (w.hit.add(t.getId())) {
                    t.hurt(p.damageSources().playerAttack(p), WAVE_DAMAGE);
                    t.knockback(0.6, -w.dir.x, -w.dir.z);
                }
            }
            burst(level, BLIGHT, next, 6, half / 3);
            if (wall || w.ticks >= WAVE_LIFE) it.remove();
        }
    }

    private static boolean canHit(ServerPlayer p, LivingEntity t) {
        if (t == p || !t.isAlive() || t.isSpectator()) return false;
        if (t instanceof Player other && !p.canHarmPlayer(other)) return false;
        if (t instanceof TamableAnimal pet && pet.isOwnedBy(p)) return false;
        return !p.isAlliedTo(t);
    }

    private static Vec3 muzzle(ServerPlayer p) {
        return p.getEyePosition().add(p.getLookAngle().scale(1.2)).add(0, -0.35, 0);
    }

    private static double rand(ServerPlayer p, double r) { return (p.getRandom().nextDouble() - 0.5) * 2 * r; }

    private static void slow(ServerPlayer p) {
        p.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN, 5, 3, false, false));
    }

    private static void burst(ServerLevel level, ParticleOptions type, Vec3 at, int count, double spread) {
        level.sendParticles(type, at.x, at.y, at.z, count, spread, spread, spread, 0);
    }

    private static void sound(ServerPlayer p, SoundEvent s, float pitch) {
        p.level().playSound(null, p.getX(), p.getY(), p.getZ(), s, SoundSource.PLAYERS, 1f, pitch);
    }
}
