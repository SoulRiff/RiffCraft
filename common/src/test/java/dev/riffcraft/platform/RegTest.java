package dev.riffcraft.platform;

import dev.riffcraft.RiffCraft;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class RegTest {
    /** 纯逻辑假实现：登记即记下名字，get() 才创建对象（与 DeferredRegister 的惰性一致）。 */
    private static final class FakeReg<T> implements Reg<T> {
        private final ResourceLocation id;
        private final Supplier<T> factory;
        private T value;
        FakeReg(String path, Supplier<T> factory, List<ResourceLocation> log) {
            this.id = RiffCraft.id(path);
            this.factory = factory;
            log.add(id);
        }
        @Override public ResourceLocation id() { return id; }
        @Override public T get() { if (value == null) value = factory.get(); return value; }
    }

    @Test
    void idMatchesRegisteredName() {
        List<ResourceLocation> log = new ArrayList<>();
        Reg<String> r = new FakeReg<>("amp_head_brit", () -> "x", log);
        assertEquals(RiffCraft.id("amp_head_brit"), r.id());
        assertEquals(log.get(0), r.id());
        assertEquals("riffcraft", r.id().getNamespace());
    }

    @Test
    void getIsLazyAndStable() {
        int[] made = {0};
        Reg<Object> r = new FakeReg<>("pedal", () -> { made[0]++; return new Object(); }, new ArrayList<>());
        assertEquals(0, made[0]);
        assertSame(r.get(), r.get());
        assertEquals(1, made[0]);
    }

    @Test
    void regIsASupplier() {
        Supplier<String> s = new FakeReg<>("a", () -> "v", new ArrayList<>());
        assertEquals("v", s.get());
    }
}
