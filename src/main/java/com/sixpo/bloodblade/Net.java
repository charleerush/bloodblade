package com.sixpo.bloodblade;

import com.sixpo.bloodblade.client.Fx;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

public class Net {
    public enum Type { FLIP, SPIN, WHIP, WAVE, CHARGE, BEAM, STOP }

    public record Key(boolean down) {}
    public record Effect(Type type, int entity, int target, Vec3 a, Vec3 b) {}

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            BloodBlade.rl("main"), () -> "1", "1"::equals, "1"::equals);

    static void register() {
        CHANNEL.messageBuilder(Key.class, 0)
                .encoder((m, buf) -> buf.writeBoolean(m.down()))
                .decoder(buf -> new Key(buf.readBoolean()))
                .consumerMainThread((m, ctx) -> {
                    ServerPlayer p = ctx.get().getSender();
                    if (p != null) Abilities.key(p, m.down());
                }).add();
        CHANNEL.messageBuilder(Effect.class, 1)
                .encoder((m, buf) -> {
                    buf.writeEnum(m.type());
                    buf.writeInt(m.entity());
                    buf.writeInt(m.target());
                    write(buf, m.a());
                    write(buf, m.b());
                })
                .decoder(buf -> new Effect(buf.readEnum(Type.class), buf.readInt(), buf.readInt(), read(buf), read(buf)))
                .consumerMainThread((m, ctx) ->
                        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> Fx.receive(m)))
                .add();
    }

    private static void write(FriendlyByteBuf buf, Vec3 v) {
        buf.writeDouble(v.x); buf.writeDouble(v.y); buf.writeDouble(v.z);
    }

    private static Vec3 read(FriendlyByteBuf buf) {
        return new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
    }

    static void send(ServerPlayer p, Type type, int target, Vec3 a, Vec3 b) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p),
                new Effect(type, p.getId(), target, a, b));
    }

    static void send(ServerPlayer p, Type type) { send(p, type, -1, Vec3.ZERO, Vec3.ZERO); }
}
