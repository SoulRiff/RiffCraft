package dev.riffcraft.block;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 回归：0.2.1 的唱机在 setLevel 里同步登记，登记会换灯、setChanged，去读还没载入完的区块，服务器主线程永远卡死（存档进不去）。
 * setLevel 跑在"区块转正"的任务里，这时读任何区块（Fabric 上连自己所在的也算）都可能等一个排在自己后面的任务。
 * 所以方块实体的 setLevel 里只许看自己的字段和方块状态，其余的事一律排到服务器任务队列（{@link DeviceLayout#schedule}）。
 * 单元测试里造不出真的 ServerLevel，这里直接检查编译出来的 setLevel 调用了什么（lambda 里的内容是推迟跑的，不算）。
 */
class ChunkLoadHookTest {
    /** setLevel 里允许直接调用的方法（类名简写.方法名）：都不碰世界。 */
    private static final Set<String> ALLOWED = Set.of(
            "BlockEntity.setLevel", "DeviceLayout.schedule",
            "ServerLevel.getServer", "MinecraftServer.getTickCount", "MinecraftServer.tell", "TickTask.<init>",
            "BlockState.getBlock", "BlockState.getValue", "ItemStack.isEmpty",
            "Boolean.booleanValue", "Integer.intValue", "RecordingDeskBlock.cell");

    /** 自己类里允许的：只看字段。 */
    private static final Set<String> ALLOWED_OWN = Set.of("getBlockState", "pending");

    @ParameterizedTest
    @ValueSource(classes = {RecordPlayerBlockEntity.class, RecordingDeskBlockEntity.class, DiscBurnerBlockEntity.class})
    void setLevelOnlySchedules(Class<?> be) throws IOException {
        List<String> calls = setLevelCalls(be);
        assertFalse(calls.isEmpty(), "setLevel not found in " + be);
        assertTrue(calls.contains("DeviceLayout.schedule"));
        Set<String> bad = new TreeSet<>(calls);
        bad.removeAll(ALLOWED);
        ALLOWED_OWN.forEach(m -> bad.remove(be.getSimpleName() + "." + m));
        assertEquals(Set.of(), bad, be.getSimpleName() + ".setLevel runs while its chunk is loading: schedule this work instead");
    }

    /** 以后别的方块实体也写了 setLevel，要加进上面那张表。 */
    @Test
    void everySetLevelHookIsChecked() throws Exception {
        Path dir = Path.of(RecordPlayerBlockEntity.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        assertTrue(Files.isDirectory(dir), "expected a classes directory: " + dir);
        Set<String> found = new TreeSet<>();
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path p : files.filter(f -> f.toString().endsWith("BlockEntity.class")).toList()) {
                try (InputStream in = Files.newInputStream(p)) {
                    if (!setLevelCalls(in).isEmpty()) found.add(p.getFileName().toString().replace(".class", ""));
                }
            }
        }
        assertEquals(Set.of("RecordPlayerBlockEntity", "RecordingDeskBlockEntity", "DiscBurnerBlockEntity"), found);
    }

    private static List<String> setLevelCalls(Class<?> c) throws IOException {
        try (InputStream in = c.getResourceAsStream(c.getSimpleName() + ".class")) {
            return setLevelCalls(in);
        }
    }

    private static List<String> setLevelCalls(InputStream classFile) throws IOException {
        List<String> out = new ArrayList<>();
        new ClassReader(classFile).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                if (!name.equals("setLevel")) return null;
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitMethodInsn(int op, String owner, String method, String d, boolean itf) {
                        out.add(owner.substring(owner.lastIndexOf('/') + 1) + "." + method);
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return out;
    }
}
