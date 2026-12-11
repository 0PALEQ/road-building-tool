package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.geometry.*;
import com.cookiecraftmods.roadbuilder.network.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import java.util.*;

final class JunctionSurfaceElevation {
    private static final double APPROACH_BLEND_WIDTH = 2.0;
    private record Chord(RoadPoint a, RoadPoint b) {}
    private record Arm(List<Chord> chords) {}
    private record ApproachHeight(double distance, double height) {}
    private final List<Arm> arms = new ArrayList<>();
    private final double fallback;
    private final boolean level;

    JunctionSurfaceElevation(RoadNode node, Collection<RoadSegment> incident) {
        fallback = node.position().y();
        level = incident.size() >= 3 && AuxiliaryLanePorts.attachments(node.id(), incident).isEmpty()
                && !RoadForkJunction.isFork(node, List.copyOf(incident));
        for (var road : incident) {
            var geometry = road.referenceGeometry();
            boolean atStart = road.startNodeId().equals(node.id());
            double length = geometry.length();
            double sampledReach = Math.min(48, length);
            int count = Math.max(1, (int) Math.ceil(sampledReach / 0.5));
            List<Chord> chords = new ArrayList<>(count);
            RoadPoint previous = atStart ? geometry.start() : geometry.end();
            for (int i = 1; i <= count; i++) {
                double offset = sampledReach * (i / (double) count);
                RoadPoint next = geometry.sample(atStart ? offset : length - offset).position();
                chords.add(new Chord(previous, next));
                previous = next;
            }
            arms.add(new Arm(chords));
        }
    }

    double height(double x, double z) {
        List<ApproachHeight> heights = new ArrayList<>(arms.size());
        double closest = Double.POSITIVE_INFINITY;
        for (Arm arm : arms) {
            double nearest = Double.POSITIVE_INFINITY;
            double height = fallback;
            for (Chord chord : arm.chords()) {
                double dx = chord.b().x() - chord.a().x();
                double dz = chord.b().z() - chord.a().z();
                double lengthSquared = dx * dx + dz * dz;
                if (lengthSquared < 1e-10) continue;
                double t = Math.max(0, Math.min(1,
                        ((x - chord.a().x()) * dx + (z - chord.a().z()) * dz) / lengthSquared));
                double offsetX = x - chord.a().x() - t * dx;
                double offsetZ = z - chord.a().z() - t * dz;
                double distanceSquared = offsetX * offsetX + offsetZ * offsetZ;
                if (distanceSquared < nearest) {
                    nearest = distanceSquared;
                    height = chord.a().y() + (chord.b().y() - chord.a().y()) * t;
                }
            }
            if (Double.isFinite(nearest)) {
                double distance = Math.sqrt(nearest);
                closest = Math.min(closest, distance);
                heights.add(new ApproachHeight(distance, height));
            }
        }
        double weighted = 0;
        double total = 0;
        for (ApproachHeight approach : heights) {
            // Blend the elevations where two approaches meet across the footprint.
            // Away from that seam the original approach elevation defines the road.
            double weight = level
                    ? Math.pow(Math.max(0, 1 - (approach.distance() - closest) / APPROACH_BLEND_WIDTH), 2)
                    : 1 / Math.pow(0.25 + approach.distance() * approach.distance(), 2);
            weighted += weight * approach.height();
            total += weight;
        }
        return total == 0 ? fallback : weighted / total;
    }

    /** Remove the old approach surface where the junction replaces its elevation. */
    static List<PlannedBlock> clearSupersededSurfaces(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension,
            List<PlannedBlock> surface,RoadNode node,
            Collection<RoadSegment> incident,int maximumBlocks,int maximumWork) {
        Map<BlockPos,PlannedBlock> blocks=new LinkedHashMap<>();
        Map<Long,Integer> columns=new HashMap<>();
        for(var b:surface) {
            blocks.put(b.position(),b);
            columns.merge(column(b.position()),b.position().getY(),Math::max);
        }
        if (blocks.size()>maximumBlocks) throw new IllegalArgumentException("junction block limit exceeded");
        for(var road:incident) {
            var resolved=RoadSurfaceResolver.resolve(road.presetSnapshot().surfaceColumns());
            if(!(resolved instanceof RoadSurfaceResolver.Result.Success success)) continue;
            var geometry=road.referenceGeometry();
            double fraction=Math.min(1,48/geometry.length());
            boolean atStart=road.startNodeId().equals(node.id());
            if(fraction<1) {
                double cut=atStart?fraction:1-fraction;
                var parts=ReferenceGeometryEditor.split(geometry,List.of(cut),List.of(geometry.sample(geometry.length()*cut).position()));
                geometry=parts.get(atStart?0:1);
            }
            var result=new RoadPathPlanner().plan(new RoadPathPlanRequest(
                    dimension,geometry,success.surface()),maximumBlocks,maximumWork,
                    ConstructionLimits.UNRESTRICTED_MAXIMUM_GRADE);
            if(!(result instanceof BlockPlanResult.Success original)) continue;
            for(var old:original.plan().blocks()) {
                Integer newY=columns.get(column(old.position()));
                if(newY==null || newY==old.position().getY()) continue;
                // Clear only the displaced road/deck and its rail, not an entire terrain column.
                for(int dy=-RoadStructurePlanner.DECK_THICKNESS;dy<=2;dy++) {
                    var pos=old.position().above(dy);
                    if(pos.getY()<=newY || blocks.containsKey(pos)) continue;
                    if(blocks.size()>=maximumBlocks) throw new IllegalArgumentException("junction block limit exceeded");
                    blocks.put(pos,new PlannedBlock(pos,Blocks.AIR.defaultBlockState()));
                }
            }
        }
        return List.copyOf(blocks.values());
    }

    private static long column(BlockPos p) { return ((long)p.getX()<<32)^(p.getZ()&0xffffffffL); }
}
