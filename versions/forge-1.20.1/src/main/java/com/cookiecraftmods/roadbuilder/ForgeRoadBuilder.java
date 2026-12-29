package com.cookiecraftmods.roadbuilder;

import com.cookiecraftmods.roadbuilder.client.RoadBuilderClient;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLEnvironment;

@Mod(RoadBuilder.MOD_ID)
public final class ForgeRoadBuilder {
    public ForgeRoadBuilder() {
        RoadBuilder.initialize();
        if (FMLEnvironment.dist == Dist.CLIENT) {
            RoadBuilderClient.initialize();
        }
    }
}
