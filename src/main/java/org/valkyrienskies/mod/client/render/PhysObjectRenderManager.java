package org.valkyrienskies.mod.client.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.resources.I18n;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.BlockPos.MutableBlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.chunk.Chunk;
import org.joml.AxisAngle4d;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.valkyrienskies.mod.common.config.VSConfig;
import org.valkyrienskies.mod.common.item.ItemPhysicsStick;
import org.valkyrienskies.mod.common.item.ItemEntityShipLinkerStick;
import org.valkyrienskies.mod.common.item.ItemShipSizeLockStick;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.util.JOML;
import valkyrienwarfare.api.TransformType;

import javax.annotation.Nullable;
import javax.annotation.ParametersAreNonnullByDefault;
import java.text.DecimalFormat;
import java.nio.FloatBuffer;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Object owned by each physObject responsible for handling all rendering operations
 *
 * @author thebest108
 */
@ParametersAreNonnullByDefault
public class PhysObjectRenderManager {
    // This pos is used to prevent Z-Buffer Errors D:
    // It's actual value is completely irrelevant as long as it's close to the
    // Ship's centerBlockPos
    public final BlockPos offsetPos;
    private final PhysicsObject parent;
    private final Map<ChunkPos, PhysRenderChunk> renderChunks;
    private final ShipFluidBoundaryRenderer fluidBoundaryRenderer = new ShipFluidBoundaryRenderer();

    //float buffers for tints due to the debug sticks
    private static final FloatBuffer physicsStickTint = GLAllocation.createDirectFloatBuffer(4)
            .put(new float[] {0.1f, 0.3f, 1f, 0.35f}).flip();
    private static final FloatBuffer linkerStickTint = GLAllocation.createDirectFloatBuffer(4)
            .put(new float[] {0.5f, 0.5f, 0.5f, 0.35f}).flip();
    private static final FloatBuffer sizeLockStickTint = GLAllocation.createDirectFloatBuffer(4)
            .put(new float[] {0.55f, 1f, 0.55f, 0.35f}).flip();

    public PhysObjectRenderManager(PhysicsObject toRender, BlockPos offsetPos) {
        this.parent = toRender;
        this.offsetPos = offsetPos;
        this.renderChunks = new HashMap<>();
        for (Chunk chunk : parent.getClaimedChunkCache()) {
            renderChunks.put(new ChunkPos(chunk.x, chunk.z), new PhysRenderChunk(parent, chunk));
        }
    }

    public void renderBlockLayer(BlockRenderLayer layerToRender, double partialTicks, int pass, ICamera camera) {
        Entity viewEntity = Minecraft.getMinecraft().getRenderViewEntity();
        if (viewEntity == null) return;
        GL11.glPushMatrix();
        Minecraft.getMinecraft().entityRenderer.enableLightmap();
        // int i = parent.wrapper.getBrightnessForRender((float) partialTicks);

        // int j = i % 65536;
        // int k = i / 65536;
        // OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, (float)
        // j, (float) k);
        // GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);

        this.applyRenderTransform(partialTicks);
        boolean tintShip = false;
        boolean linkerSelected = false;
        for (EntityPlayer player : this.parent.getWorld().playerEntities) {
            if (!player.isEntityAlive() || player.isSpectator()) continue;
            int dimension = this.parent.getWorld().provider.getDimension();
            if (ItemEntityShipLinkerStick.isSelectedShip(player.getHeldItemMainhand(), dimension, this.parent.getUuid())
                    || ItemEntityShipLinkerStick.isSelectedShip(player.getHeldItemOffhand(), dimension, this.parent.getUuid())) {
                linkerSelected = true;
                break;
            }
            if (ItemPhysicsStick.isMovingShip(player.getHeldItemMainhand(), dimension, this.parent.getUuid())
                    || ItemPhysicsStick.isMovingShip(player.getHeldItemOffhand(), dimension, this.parent.getUuid())) {
                tintShip = true;
            }
        }
        boolean sizeLocked = ItemShipSizeLockStick.shouldHighlightLockedShip(
                this.parent.getShipData(), Minecraft.getMinecraft().player);
        tintShip |= linkerSelected || sizeLocked;
        int tintUniform = -1;
        int activeProgram = 0;
        if (tintShip) activeProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        if (tintShip && activeProgram != 0) {
            String uniformName;
            if (sizeLocked) uniformName = "sizeLockStickTint";
            else if (linkerSelected) uniformName = "linkerStickTint";
            else uniformName = "physicsStickTint";
            tintUniform = GL20.glGetUniformLocation(activeProgram, uniformName);
            if (tintUniform >= 0) GL20.glUniform1f(tintUniform, 0.35f);
        }
        boolean fixedFunctionTint = tintShip && activeProgram == 0;
        if (fixedFunctionTint) {
            // Apply the tint after vertex colors and the lightmap, preserving texture alpha.
            GlStateManager.setActiveTexture(OpenGlHelper.GL_TEXTURE2);
            GlStateManager.enableTexture2D();
            Minecraft.getMinecraft().getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
            GlStateManager.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, OpenGlHelper.GL_COMBINE);
            GlStateManager.glTexEnvi(GL11.GL_TEXTURE_ENV, OpenGlHelper.GL_COMBINE_RGB, OpenGlHelper.GL_INTERPOLATE);
            GlStateManager.glTexEnvi(GL11.GL_TEXTURE_ENV, OpenGlHelper.GL_SOURCE0_RGB, OpenGlHelper.GL_CONSTANT);
            GlStateManager.glTexEnvi(GL11.GL_TEXTURE_ENV, OpenGlHelper.GL_SOURCE1_RGB, OpenGlHelper.GL_PREVIOUS);
            GlStateManager.glTexEnvi(GL11.GL_TEXTURE_ENV, OpenGlHelper.GL_SOURCE2_RGB, OpenGlHelper.GL_CONSTANT);
            GlStateManager.glTexEnvi(GL11.GL_TEXTURE_ENV, OpenGlHelper.GL_OPERAND0_RGB, GL11.GL_SRC_COLOR);
            GlStateManager.glTexEnvi(GL11.GL_TEXTURE_ENV, OpenGlHelper.GL_OPERAND1_RGB, GL11.GL_SRC_COLOR);
            GlStateManager.glTexEnvi(GL11.GL_TEXTURE_ENV, OpenGlHelper.GL_OPERAND2_RGB, GL11.GL_SRC_ALPHA);
            GlStateManager.glTexEnvi(GL11.GL_TEXTURE_ENV, OpenGlHelper.GL_COMBINE_ALPHA, GL11.GL_REPLACE);
            GlStateManager.glTexEnvi(GL11.GL_TEXTURE_ENV, OpenGlHelper.GL_SOURCE0_ALPHA, OpenGlHelper.GL_PREVIOUS);
            GlStateManager.glTexEnvi(GL11.GL_TEXTURE_ENV, OpenGlHelper.GL_OPERAND0_ALPHA, GL11.GL_SRC_ALPHA);

            FloatBuffer tintColor;
            if (sizeLocked) tintColor = sizeLockStickTint;
            else if (linkerSelected) tintColor = linkerStickTint;
            else tintColor = physicsStickTint;

            GlStateManager.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, tintColor);
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        }
        ShipFluidBoundaryRenderer.render(this.fluidBoundaryRenderer, this.parent, layerToRender, this.offsetPos);
        Collection<PhysRenderChunk> chunks = this.renderChunks.values();
        if (layerToRender == BlockRenderLayer.TRANSLUCENT) {
            Vector3d cameraPosition = ShipTranslucentMesh.getCameraPosition(
                    viewEntity, partialTicks,
                    this.parent.getShipTransformationManager().getRenderTransform()
            );
            List<PhysRenderChunk> sortedChunks = new ArrayList<>(chunks);
            sortedChunks.sort(Comparator.comparingDouble((PhysRenderChunk renderChunk) -> cameraPosition.distanceSquared(
                    (renderChunk.chunk.x << 4) + 8D, cameraPosition.y, (renderChunk.chunk.z << 4) + 8D)).reversed());
            chunks = sortedChunks;
        }
        for (PhysRenderChunk renderChunk : chunks) {
            renderChunk.renderBlockLayer(layerToRender, partialTicks, pass, camera);
        }

        if (tintUniform >= 0) GL20.glUniform1f(tintUniform, 0f);
        if (fixedFunctionTint) {
            GlStateManager.setActiveTexture(OpenGlHelper.GL_TEXTURE2);
            GlStateManager.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
            GlStateManager.disableTexture2D();
            GlStateManager.bindTexture(0);
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        }
        Minecraft.getMinecraft().entityRenderer.disableLightmap();
        GL11.glPopMatrix();
    }

    public void killRenderers() {
        if (renderChunks != null) {
            for (PhysRenderChunk renderChunk : renderChunks.values()) {
                renderChunk.killRenderChunk();
            }
        }
    }

    public void updateRange(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, @Nullable IBlockState previousState) {
        if (this.renderChunks == null || this.parent == null || this.parent.getChunkClaim() == null) {
            return;
        }

        int minChunkX = minX >> 4;
        int maxChunkX = maxX >> 4;
        int minChunkZ = minZ >> 4;
        int maxChunkZ = maxZ >> 4;

        int minBlockArrayY = Math.max(0, minY >> 4);
        int maxBlockArrayY = Math.min(15, maxY >> 4);
        boolean[] layersToUpdate = null;

        // Light propagation can notify every voxel in several new storage sections. It changes
        // vertex lighting, not block geometry or tile entities, so queue those sections directly.
        if (previousState != null) {
            BlockRenderLayer[] renderLayers = BlockRenderLayer.values();
            layersToUpdate = new boolean[renderLayers.length];
            for (BlockRenderLayer renderLayer : renderLayers) {
                if (previousState.getBlock().canRenderInLayer(previousState, renderLayer)) {
                    layersToUpdate[renderLayer.ordinal()] = true;
                }
            }

            MutableBlockPos blockPos = new MutableBlockPos();
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    for (int y = Math.max(0, minY); y <= Math.min(255, maxY); y++) {
                        blockPos.setPos(x, y, z);
                        IBlockState state = this.parent.getWorld().getBlockState(blockPos);
                        for (BlockRenderLayer renderLayer : renderLayers) {
                            if (state.getBlock().canRenderInLayer(state, renderLayer)) {
                                layersToUpdate[renderLayer.ordinal()] = true;
                            }
                        }
                    }
                }
            }
        }

        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                ChunkPos pos = new ChunkPos(chunkX, chunkZ);
                PhysRenderChunk renderChunk = this.renderChunks.get(pos);
                if (renderChunk != null) renderChunk.updateLayers(minBlockArrayY, maxBlockArrayY, layersToUpdate);
            }
        }
    }

    public boolean shouldRender(ICamera camera) {
        return camera.isBoundingBoxInFrustum(parent.getShipBoundingBox());
    }

    public void applyRenderTransform(double partialTicks) {
        applyRenderTransform(partialTicks, false);
    }

    public void applyInverseTransform(double partialTicks) {
        applyRenderTransform(partialTicks, true);
    }

    private void applyRenderTransform(double partialTicks, boolean inverse) {
        Vector3dc centerOfRotation = parent.getCenterCoord();

        Entity player = Objects.requireNonNull(Minecraft.getMinecraft().getRenderViewEntity());

        double p0 = player.lastTickPosX
            + (player.posX - player.lastTickPosX)
            * partialTicks;
        double p1 = player.lastTickPosY
            + (player.posY - player.lastTickPosY)
            * partialTicks;
        double p2 = player.lastTickPosZ
            + (player.posZ - player.lastTickPosZ)
            * partialTicks;

        ShipTransform renderTransform = parent.getShipTransformationManager().getRenderTransform();

        Vector3d renderPos = renderTransform.getSubspaceToGlobal()
            .transformPosition(centerOfRotation, new Vector3d());
        
        // Offset pos is used to prevent floating point errors when rendering stuff thats very far away.
        double offsetX = offsetPos.getX() - centerOfRotation.x();
        double offsetY = offsetPos.getY() - centerOfRotation.y();
        double offsetZ = offsetPos.getZ() - centerOfRotation.z();

        if (inverse) {
            AxisAngle4d rotation = new AxisAngle4d().set(renderTransform.getGlobalToSubspace());

            GL11.glTranslated(-offsetX, -offsetY, -offsetZ);
            GL11.glRotated(Math.toDegrees(rotation.angle), rotation.x, rotation.y, rotation.z);
            GL11.glTranslated(p0 - renderPos.x, p1 - renderPos.y, p2 - renderPos.z);
        } else {
            AxisAngle4d rotation = new AxisAngle4d().set(renderTransform.getSubspaceToGlobal());

            GL11.glTranslated(-p0 + renderPos.x, -p1 + renderPos.y, -p2 + renderPos.z);
            GL11.glRotated(Math.toDegrees(rotation.angle), rotation.x, rotation.y, rotation.z);
            GL11.glTranslated(offsetX, offsetY, offsetZ);
        }
    }

    /**
     * @see #renderDebugInfo(double, double, double)
     */
    public void renderDebugInfo(Vector3dc offset) {
        this.renderDebugInfo(offset.x(), offset.y(), offset.z());
    }

    /**
     * Renders bounding boxes for this ship's AABB and center of mass relative to the offset
     * (probably the negative player's position). Used in F3+D
     */
    public void renderDebugInfo(double offsetX, double offsetY, double offsetZ) {
        GlStateManager.pushMatrix();

        AxisAlignedBB shipBB = this.parent.getShipBB().offset(offsetX, offsetY, offsetZ);
        ShipTransform renderTransform = this.parent.getShipTransformationManager().getRenderTransform();

        Vector3dc centerOfMass = this.parent.getShipData().getInertiaData().getGameTickCenterOfMass();
        Vector3d centerOfMassPos = new Vector3d(centerOfMass);
        this.parent.getShipTransformationManager().getRenderTransform().transformPosition(centerOfMassPos, TransformType.SUBSPACE_TO_GLOBAL);

        AxisAlignedBB centerOfMassBB = new AxisAlignedBB(JOML.toMinecraft(centerOfMassPos), JOML.toMinecraft(centerOfMassPos))
            .grow(.1).offset(offsetX, offsetY, offsetZ);

        GlStateManager.depthMask(false);
        GlStateManager.disableTexture2D();
        GlStateManager.disableLighting();
        GlStateManager.disableCull();
        GlStateManager.disableBlend();

        // Draw the bounding box for the ship.
        RenderGlobal.drawSelectionBoundingBox(shipBB, 1.0F, 1.0F, 1.0F, 1.0F);


        // region Render claimed chunks
        if (VSConfig.renderShipChunkClaimsInDebug) {
            GlStateManager.pushMatrix();

            GlStateManager.translate((float) renderTransform.getPosX() + offsetX, (float) renderTransform.getPosY() + offsetY, (float) renderTransform.getPosZ() + offsetZ);

            Vector3dc angles = renderTransform.getSubspaceToGlobal().getEulerAnglesZYX(new Vector3d());

            GlStateManager.rotate((float) Math.toDegrees(angles.z()), 0, 0, 1);
            GlStateManager.rotate((float) Math.toDegrees(angles.y()), 0, 1, 0);
            GlStateManager.rotate((float) Math.toDegrees(angles.x()), 1, 0, 0);

            for (ChunkPos claimedChunk : parent.getChunkClaim()) {
                AxisAlignedBB claimBB = new AxisAlignedBB(claimedChunk.getXStart() + .1, renderTransform.getCenterCoord().y() - 8 + 0.1, claimedChunk.getZStart() + .1, claimedChunk.getXEnd() + .9, renderTransform.getCenterCoord().y() + 8 - .1, claimedChunk.getZEnd() + .9);
                claimBB = claimBB.offset(-renderTransform.getCenterCoord().x(), -renderTransform.getCenterCoord().y(), -renderTransform.getCenterCoord().z());
                RenderGlobal.drawSelectionBoundingBox(claimBB, 0, 1.0F, 0, 1.0F);
            }
            GlStateManager.popMatrix();
        }
        // endregion

        // Draw the center of mass bounding box.
        GlStateManager.disableDepth();
        RenderGlobal.drawSelectionBoundingBox(centerOfMassBB, 0, 0, 1.0F, 1.0F);
        GlStateManager.enableDepth();

        GlStateManager.enableTexture2D();
        GlStateManager.enableLighting();
        GlStateManager.enableCull();
        GlStateManager.disableBlend();
        GlStateManager.depthMask(true);

        //show ship name
        String shipNameStr = I18n.format("debug.valkyrienskies.ship_name", this.parent.getShipData().getName());
        this.renderTextBox(
                shipNameStr, renderTransform.getPosX(), renderTransform.getPosY() + 1.5D, renderTransform.getPosZ(),
                offsetX, offsetY, offsetZ
        );

        //show the numerical value of the center of mass
        String centerOfMassStr = I18n.format(
                "debug.valkyrienskies.center_of_mass",
                centerOfMassPos.toString(new DecimalFormat("############.##"))
        );
        this.renderTextBox(
                centerOfMassStr, renderTransform.getPosX(), renderTransform.getPosY() + 1D, renderTransform.getPosZ(),
                offsetX, offsetY, offsetZ
        );

        //show mass
        String massStr = I18n.format("debug.valkyrienskies.mass", this.parent.getShipData().getInertiaData().getGameTickMass());
        this.renderTextBox(
                massStr, renderTransform.getPosX(), renderTransform.getPosY() + 0.5D, renderTransform.getPosZ(),
                offsetX, offsetY, offsetZ
        );

        //debug velocities
        if (VSConfig.showVelocitiesInDebug) {
            Vector3d linearVelocity = new Vector3d(this.parent.getPhysicsData().getLinearVelocity());
            String linearVelocityStr = I18n.format(
                    "debug.valkyrienskies.linear_velocity",
                    linearVelocity.toString(new DecimalFormat("############.##"))
            );
            this.renderTextBox(
                    linearVelocityStr, renderTransform.getPosX(), renderTransform.getPosY(), renderTransform.getPosZ(),
                    offsetX, offsetY, offsetZ
            );

            Vector3d angularVelocity = new Vector3d(this.parent.getPhysicsData().getAngularVelocity());
            String angularVelocityStr = I18n.format(
                    "debug.valkyrienskies.angular_velocity",
                    angularVelocity.toString(new DecimalFormat("############.##"))
            );
            this.renderTextBox(
                    angularVelocityStr, renderTransform.getPosX(), renderTransform.getPosY() - 0.5D, renderTransform.getPosZ(),
                    offsetX, offsetY, offsetZ
            );
        }

        GlStateManager.popMatrix();
    }

    /**
     * Renders a text box in the world at the position xyz, with the render offset provided. (Render offset not included
     * in text box distance check).
     */
    private void renderTextBox(String str, double posX, double posY, double posZ, double offsetX, double offsetY, double offsetZ) {
        Minecraft mc = Minecraft.getMinecraft();
        Entity renderViewEntity = mc.getRenderViewEntity();
        if (renderViewEntity == null) {
            return; // Skip rendering
        }
        final double maxDistance = 64;
        double d0 = new Vec3d(posX, posY, posZ)
            .squareDistanceTo(renderViewEntity.getPositionVector());

        if (d0 <= maxDistance * maxDistance) {
            float playerYaw = mc.getRenderManager().playerViewY;
            float playerPitch = mc.getRenderManager().playerViewX;
            boolean isThirdPersonFrontal = mc.getRenderManager().options.thirdPersonView == 2;
            EntityRenderer.drawNameplate(mc.getRenderManager().getFontRenderer(), str,
                (float) (posX + offsetX), (float) (posY + offsetY), (float) (posZ + offsetZ),
                0, playerYaw, playerPitch, isThirdPersonFrontal, false);
        }
    }

    /**
     * Called when a chunk is being replaced with a new one. We replace the old chunk renderer with a new one as well.
     */
    public void updateChunk(Chunk chunk) {
        ShipDynamicLighting.invalidate(this.parent.getWorld(), new BlockPos(chunk.x << 4, 0, chunk.z << 4));
        ChunkPos chunkPos = new ChunkPos(chunk.x, chunk.z);
        PhysRenderChunk oldRenderer = renderChunks.get(chunkPos);
        if (oldRenderer != null) {
            oldRenderer.killRenderChunk();
        }
        renderChunks.put(chunkPos, new PhysRenderChunk(parent, chunk));
    }
}
