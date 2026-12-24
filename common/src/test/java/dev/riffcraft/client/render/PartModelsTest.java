package dev.riffcraft.client.render;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 部件模型 id：资源文件 models/part/*.json → 模型 id part/*（加载器按这个 id 额外加载、查找）。 */
class PartModelsTest {
    @Test
    void fileToModelId() {
        assertEquals(ResourceLocation.fromNamespaceAndPath("riffcraft", "part/turntable_platter"),
                PartModels.modelId(ResourceLocation.fromNamespaceAndPath("riffcraft", "models/part/turntable_platter.json")));
        assertEquals(ResourceLocation.fromNamespaceAndPath("addon", "part/sub/arm"),
                PartModels.modelId(ResourceLocation.fromNamespaceAndPath("addon", "models/part/sub/arm.json")));
    }

    @Test
    void otherModsPartFoldersIgnored() {
        // 整合包里别的模组（例如 AE2）也有 models/part/：不能被我们当独立模型再加载、烘焙一遍
        var ids = PartModels.ids(List.of(ResourceLocation.fromNamespaceAndPath("othermod", "models/part/x.json"),
                ResourceLocation.fromNamespaceAndPath("riffcraft", "models/part/platter.json")));
        assertEquals(List.of(ResourceLocation.fromNamespaceAndPath("riffcraft", "part/platter")), ids);
    }

    @Test
    void idsSortedAndEmptyIsFine() {
        assertEquals(List.of(), PartModels.ids(List.of()));
        var ids = PartModels.ids(List.of(ResourceLocation.fromNamespaceAndPath("riffcraft", "models/part/b.json"),
                ResourceLocation.fromNamespaceAndPath("riffcraft", "models/part/a.json")));
        assertEquals(List.of(ResourceLocation.fromNamespaceAndPath("riffcraft", "part/a"),
                ResourceLocation.fromNamespaceAndPath("riffcraft", "part/b")), ids);
    }
}
