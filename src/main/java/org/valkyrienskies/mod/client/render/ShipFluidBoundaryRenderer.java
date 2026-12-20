package org.valkyrienskies.mod.client.render;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.IFluidBlock;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.lwjgl.opengl.GL11;
import org.valkyrienskies.mod.common.ships.fluids.ShipWaterVolume;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.ships.ship_world.ShipLighting;

import javax.annotation.ParametersAreNonnullByDefault;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Supplies inward fluid surfaces along the boundary of the ship's fluid cutout.
 * */
@ParametersAreNonnullByDefault
public class ShipFluidBoundaryRenderer {
    @Nullable
    private ShipWaterVolume.Snapshot snapshot;
    private int[] faces = new int[0];
    private final Matrix4d transform = new Matrix4d();
    private long worldTick = Long.MIN_VALUE;
    private TextureAtlasSprite atlasStamp;
    private final Map<BlockRenderLayer, BufferBuilder.State> layers = new EnumMap<>(BlockRenderLayer.class);
    private final Map<BlockRenderLayer, BufferBuilder> builders = new EnumMap<>(BlockRenderLayer.class);
    private final Long2ObjectOpenHashMap<FluidCell> cells = new Long2ObjectOpenHashMap<>();
    private final Map<IBlockState, FluidMaterial> materials = new IdentityHashMap<>();

    public static void render(ShipFluidBoundaryRenderer renderer, PhysicsObject ship, BlockRenderLayer layer, BlockPos offset) {
        ShipWaterVolume.Snapshot current = ship.getWaterVolume().getSnapshot();
        if (current.mask().isEmpty()) return;
        Minecraft minecraft = Minecraft.getMinecraft();
        World world = ship.getWorld();
        ShipTransform renderTransform = ship.getShipTransformationManager().getRenderTransform();
        TextureMap atlas = minecraft.getTextureMapBlocks();
        TextureAtlasSprite stamp = atlas.getAtlasSprite("minecraft:blocks/water_still");
        long tick = world.getTotalWorldTime();
        boolean refresh = renderer.snapshot != current || renderer.worldTick != tick || renderer.atlasStamp != stamp;
        if (refresh || !renderer.transform.equals(renderTransform.getSubspaceToGlobal())) {
            if (refresh) {
                renderer.cells.clear();
                renderer.materials.clear();
            }
            if (renderer.snapshot != current) renderer.faces = collectFaces(current);
            renderer.snapshot = current;
            renderer.worldTick = tick;
            renderer.transform.set(renderTransform.getSubspaceToGlobal());
            renderer.atlasStamp = stamp;
            renderer.layers.clear();
            for (BufferBuilder builder : renderer.builders.values()) {
                builder.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
            }
            visitFaces(world, current, renderTransform, renderer.faces, renderer.cells, (cell, pos, side, vertices, vertexCount) -> {
                if (cell.material == null) {
                    IBlockState state = cell.sample.state();
                    FluidMaterial material = renderer.materials.get(state);
                    if (material == null) {
                        Fluid fluid;
                        if (state.getBlock() instanceof IFluidBlock block) fluid = block.getFluid();
                        else fluid = FluidRegistry.lookupFluidForBlock(state.getBlock());
                        if (fluid == null) return;
                        material = new FluidMaterial(fluid, state, atlas, renderer.builders);
                        renderer.materials.put(state, material);
                    }
                    cell.material = material;
                    if (state.getBlock() instanceof BlockLiquid) {
                        cell.color = 0xFF000000 | minecraft.getBlockColors().colorMultiplier(state, world, cell.position, 0) & 0xFFFFFF;
                    }
                    else cell.color = material.fluid.getColor(world, cell.position);
                    cell.light = ShipLighting.getWorldLight(world, cell.position, material.fluid.getLuminosity(world, cell.position));
                }
                TextureAtlasSprite sprite = side.getAxis() == EnumFacing.Axis.Y ? cell.material.top : cell.material.wall;
                if (sprite == null) return;
                int color = cell.color;
                int light = cell.light;
                for (BufferBuilder builder : cell.material.buffers) {
                    int triangles = vertexCount - 2;
                    if (vertexCount == 4) triangles = 1;
                    for (int triangle = 1; triangle <= triangles; triangle++) {
                        for (int corner = 0; corner < 4; corner++) {
                            int vertex;
                            if (vertexCount == 4) vertex = corner;
                            else vertex = switch (corner) {
                                case 0 -> 0;
                                case 1 -> triangle;
                                default -> triangle + 1;
                            };
                            Vector3d point = vertices[vertex];
                            double u;
                            double v;
                            if (side.getAxis() == EnumFacing.Axis.X) u = point.z - pos.getZ();
                            else u = point.x - pos.getX();
                            if (side.getAxis() == EnumFacing.Axis.Y) v = point.z - pos.getZ();
                            else v = 1D - (point.y - pos.getY());
                            builder.pos(point.x - offset.getX(), point.y - offset.getY(), point.z - offset.getZ())
                                    .color(color >> 16 & 255, color >> 8 & 255, color & 255, color >>> 24)
                                    .tex(sprite.getInterpolatedU(u * 16D), sprite.getInterpolatedV(v * 16D))
                                    .lightmap(light >> 16 & 65535, light & 65535).endVertex();
                        }
                    }
                }
            });
            for (Map.Entry<BlockRenderLayer, BufferBuilder> entry : renderer.builders.entrySet()) {
                if (entry.getValue().getVertexCount() > 0) {
                    renderer.layers.put(entry.getKey(), entry.getValue().getVertexState());
                }
                entry.getValue().finishDrawing();
            }
        }
        BufferBuilder.State state = renderer.layers.get(layer);
        if (state == null) return;
        minecraft.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        Tessellator tessellator = Tessellator.getInstance();
        tessellator.getBuffer().begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
        tessellator.getBuffer().setVertexState(state);
        tessellator.draw();
    }

    public static int[] collectFaces(ShipWaterVolume.Snapshot snapshot) {
        IntArrayList faces = new IntArrayList();
        for (int index = snapshot.mask().nextSetBit(0); index >= 0; index = snapshot.mask().nextSetBit(index + 1)) {
            int x = index % snapshot.sizeX();
            int y = index / snapshot.sizeX() % snapshot.sizeY();
            int z = index / (snapshot.sizeX() * snapshot.sizeY());
            for (EnumFacing side : EnumFacing.values()) {
                int nx = x + side.getXOffset();
                int ny = y + side.getYOffset();
                int nz = z + side.getZOffset();
                if (nx >= 0 && nx < snapshot.sizeX() && ny >= 0 && ny < snapshot.sizeY() && nz >= 0 && nz < snapshot.sizeZ()
                        && snapshot.mask().get(nx + snapshot.sizeX() * (ny + snapshot.sizeY() * nz))) continue;
                faces.add(index * 6 + side.getIndex());
            }
        }
        return faces.toIntArray();
    }

    public static List<Face> build(World world, ShipWaterVolume.Snapshot snapshot, ShipTransform transform, int[] faces) {
        List<Face> surfaces = new ArrayList<>();
        visitFaces(world, snapshot, transform, faces, new Long2ObjectOpenHashMap<>(), (cell, pos, side, vertices, count) -> {
            List<Vector3d> local = new ArrayList<>(count);
            for (int i = 0; i < count; i++) local.add(new Vector3d(vertices[i]));
            surfaces.add(new Face(cell.sample.state(), cell.position, pos, side, local));
        });
        return surfaces;
    }

    private static void visitFaces(
            World world, ShipWaterVolume.Snapshot snapshot, ShipTransform transform, int[] faces,
            Long2ObjectOpenHashMap<FluidCell> cells, FaceConsumer consumer
    ) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        Vector3d[] polygon = new Vector3d[4];
        Vector3d[] clipped = new Vector3d[10];
        Vector3d[] scratch = new Vector3d[10];
        for (int i = 0; i < 10; i++) {
            if (i < 4) polygon[i] = new Vector3d();
            clipped[i] = new Vector3d();
            scratch[i] = new Vector3d();
        }
        Vector3d minimum = new Vector3d();
        Vector3d maximum = new Vector3d();
        Vector3d firstEdge = new Vector3d();
        Vector3d secondEdge = new Vector3d();
        for (int encoded : faces) {
            int index = encoded / 6;
            EnumFacing side = EnumFacing.byIndex(encoded % 6);
            BlockPos pos = snapshot.origin().add(
                    index % snapshot.sizeX(),
                    index / snapshot.sizeX() % snapshot.sizeY(),
                    index / (snapshot.sizeX() * snapshot.sizeY())
            );

            //fix strange z fighting between water and fluidloggable when far away
            BlockPos neighbor = pos.offset(side);
            int nx = neighbor.getX() - snapshot.origin().getX();
            int ny = neighbor.getY() - snapshot.origin().getY();
            int nz = neighbor.getZ() - snapshot.origin().getZ();
            if (nx >= 0 && nx < snapshot.sizeX() && ny >= 0 && ny < snapshot.sizeY()
                    && nz >= 0 && nz < snapshot.sizeZ() && world.isBlockLoaded(neighbor, false)) {
                IBlockState state = world.getBlockState(neighbor).getActualState(world, neighbor);
                if (state.getBlockFaceShape(world, neighbor, side.getOpposite()) == BlockFaceShape.SOLID) continue;
            }

            int axis = switch (side.getAxis()) { case X -> 0; case Y -> 1; case Z -> 2; };
            minimum.set(Double.MAX_VALUE);
            maximum.set(-Double.MAX_VALUE);
            for (int corner = 0; corner < 4; corner++) {
                int ordered = side.getAxisDirection() == EnumFacing.AxisDirection.POSITIVE ? 3 - corner : corner;
                Vector3d point = polygon[corner].set(pos.getX(), pos.getY(), pos.getZ());
                point.setComponent(axis, point.get(axis) + (side.getAxisDirection() == EnumFacing.AxisDirection.POSITIVE ? 1D : 0D));
                if (ordered == 1 || ordered == 2) point.setComponent((axis + 1) % 3, point.get((axis + 1) % 3) + 1D);
                if (ordered >= 2) point.setComponent((axis + 2) % 3, point.get((axis + 2) % 3) + 1D);
                point.add(side.getXOffset() * 0.0001D, side.getYOffset() * 0.0001D, side.getZOffset() * 0.0001D);
                transform.getSubspaceToGlobal().transformPosition(point);
                minimum.min(point);
                maximum.max(point);
            }
            for (int z = (int) Math.floor(minimum.z); z <= Math.floor(maximum.z); z++) {
                for (int y = (int) Math.floor(minimum.y); y <= Math.floor(maximum.y); y++) {
                    for (int x = (int) Math.floor(minimum.x); x <= Math.floor(maximum.x); x++) {
                        long key = cursor.setPos(x, y, z).toLong();
                        FluidCell cell = cells.get(key);
                        if (cell == null) {
                            if (cells.containsKey(key)) continue;
                            BlockPos worldPos = cursor.toImmutable();
                            ShipWaterVolume.FluidSample sample = ShipWaterVolume.fluidSample(world, worldPos);
                            if (sample != null) cell = new FluidCell(worldPos, sample);
                            cells.put(key, cell);
                            if (cell == null) continue;
                        }
                        ShipWaterVolume.FluidSample fluid = cell.sample;
                        if (fluid.maxY() < minimum.y || fluid.minY() > maximum.y) continue;
                        int count = 4;
                        for (int i = 0; i < count; i++) clipped[i].set(polygon[i]);
                        // A convex quad gains at most one vertex per clipping plane.
                        for (int component = 0; component < 3 && count >= 3; component++) {
                            double lower = switch (component) { case 0 -> x; case 1 -> fluid.minY(); default -> z; };
                            double upper = switch (component) { case 0 -> x + 1D; case 1 -> fluid.maxY(); default -> z + 1D; };
                            if (lower > minimum.get(component)) {
                                count = clip(clipped, count, component, lower, true, scratch);
                                Vector3d[] swap = clipped;
                                clipped = scratch;
                                scratch = swap;
                            }
                            if (count >= 3 && upper < maximum.get(component)) {
                                count = clip(clipped, count, component, upper, false, scratch);
                                Vector3d[] swap = clipped;
                                clipped = scratch;
                                scratch = swap;
                            }
                        }
                        if (count < 3) continue;
                        double area = 0D;
                        for (int i = 1; i < count - 1; i++) {
                            area += firstEdge.set(clipped[i]).sub(clipped[0])
                                    .cross(secondEdge.set(clipped[i + 1]).sub(clipped[0])).length();
                        }
                        if (area < 0.00000001D) continue;
                        for (int i = 0; i < count; i++) {
                            transform.getGlobalToSubspace().transformPosition(clipped[i]);
                        }
                        consumer.accept(cell, pos, side, clipped, count);
                    }
                }
            }
        }
    }

    private static int clip(Vector3d[] polygon, int count, int axis, double boundary, boolean lower, Vector3d[] clipped) {
        int size = 0;
        Vector3d previous = polygon[count - 1];
        double previousDistance = previous.get(axis) - boundary;
        if (!lower) previousDistance = -previousDistance;
        for (int i = 0; i < count; i++) {
            Vector3d point = polygon[i];
            double distance = point.get(axis) - boundary;
            if (!lower) distance = -distance;
            if ((distance > 0D && previousDistance < 0D) || (distance < 0D && previousDistance > 0D)) {
                clipped[size++].set(previous).lerp(point, previousDistance / (previousDistance - distance));
            }
            if (distance >= 0D) clipped[size++].set(point);
            previous = point;
            previousDistance = distance;
        }
        return size;
    }

    public record Face(IBlockState state, BlockPos worldPos, BlockPos localPos, EnumFacing side, List<Vector3d> vertices) {}


    private static class FluidCell {
        private final BlockPos position;
        private final ShipWaterVolume.FluidSample sample;
        @Nullable
        private FluidMaterial material;
        private int color;
        private int light;

        private FluidCell(BlockPos position, ShipWaterVolume.FluidSample sample) {
            this.position = position;
            this.sample = sample;
        }
    }

    private static class FluidMaterial {
        private final Fluid fluid;
        @Nullable
        private final TextureAtlasSprite top;
        @Nullable
        private final TextureAtlasSprite wall;
        private final BufferBuilder[] buffers;

        private FluidMaterial(Fluid fluid, IBlockState state, TextureMap atlas, Map<BlockRenderLayer, BufferBuilder> builders) {
            this.fluid = fluid;
            ResourceLocation still = fluid.getStill();
            ResourceLocation flowing = fluid.getFlowing();
            this.top = still == null ? null : atlas.getAtlasSprite(still.toString());
            this.wall = flowing == null ? this.top : atlas.getAtlasSprite(flowing.toString());
            List<BufferBuilder> targets = new ArrayList<>();
            for (BlockRenderLayer layer : BlockRenderLayer.values()) {
                if (!state.getBlock().canRenderInLayer(state, layer)) continue;
                targets.add(builders.computeIfAbsent(layer, ignored -> {
                    BufferBuilder buffer = new BufferBuilder(4096);
                    buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
                    return buffer;
                }));
            }
            this.buffers = targets.toArray(BufferBuilder[]::new);
        }
    }

    @FunctionalInterface
    private interface FaceConsumer {
        // The vertex array belongs to the clipper and is reused after this call.
        void accept(FluidCell cell, BlockPos localPos, EnumFacing side, Vector3d[] vertices, int count);
    }
}
