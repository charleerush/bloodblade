package com.sixpo.bloodblade;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

@Mod(BloodBlade.ID)
public class BloodBlade {
    public static final String ID = "bloodblade";
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, ID);
    private static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(Registries.SOUND_EVENT, ID);

    public static final RegistryObject<Item> BLADE = ITEMS.register("blood_blade", BloodBladeItem::new);
    public static final RegistryObject<SoundEvent> SWING = sound("swing"), FLIP = sound("flip"),
            WHIP_THROW = sound("whip_throw"), WHIP_HIT = sound("whip_hit"), WAVE = sound("wave"),
            SAW = sound("saw"), CHARGE = sound("charge"), BEAM = sound("beam");

    private static RegistryObject<SoundEvent> sound(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(rl(name)));
    }

    public static ResourceLocation rl(String path) { return new ResourceLocation(ID, path); }

    public BloodBlade() {
        IEventBus bus = FMLJavaModLoadingContext.get().getModEventBus();
        ITEMS.register(bus);
        SOUNDS.register(bus);
        bus.addListener((BuildCreativeModeTabContentsEvent e) -> {
            if (e.getTabKey() == CreativeModeTabs.COMBAT) e.accept(BLADE.get());
        });
        Net.register();
    }
}
