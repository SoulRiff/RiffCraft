package dev.riffcraft.platform;

import net.minecraft.resources.ResourceLocation;

import java.util.function.Supplier;

/** 一次注册的句柄。注册完成之后才可调用 {@link #get()}（NeoForge 惰性注册，Fabric 立即注册）。 */
public interface Reg<T> extends Supplier<T> {
    ResourceLocation id();
}
