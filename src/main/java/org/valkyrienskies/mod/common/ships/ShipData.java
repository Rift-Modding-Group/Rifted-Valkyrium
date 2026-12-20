package org.valkyrienskies.mod.common.ships;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.googlecode.cqengine.attribute.Attribute;
import com.googlecode.cqengine.attribute.MultiValueAttribute;
import com.googlecode.cqengine.query.option.QueryOptions;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import org.jetbrains.annotations.NotNull;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.mod.common.ships.chunk_claims.VSChunkClaim;
import org.valkyrienskies.mod.common.ships.physics_data.ShipInertiaData;
import org.valkyrienskies.mod.common.ships.physics_data.ShipPhysicsData;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.ship_world.IPhysObjectWorld;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsStickController;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import org.valkyrienskies.mod.common.util.cqengine.ConcurrentUpdatableIndexedCollection;
import org.valkyrienskies.mod.common.util.datastructures.IBlockPosSet;
import org.valkyrienskies.mod.common.util.datastructures.IBlockPosSetAABB;
import org.valkyrienskies.mod.common.util.datastructures.SmallBlockPosSet;
import org.valkyrienskies.mod.common.util.datastructures.SmallBlockPosSetAABB;
import org.valkyrienskies.mod.common.util.jackson.annotations.PacketIgnore;
import valkyrienwarfare.api.IShipData;
import valkyrienwarfare.api.ShipBlockBlacklist;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static com.googlecode.cqengine.query.QueryFactory.*;

/**
 * One of these objects will represent a ship. You can obtain a physics object for that ship (if one
 * is available), by calling {@link IPhysObjectWorld#getPhysObjectFromUUID(UUID)}.
 */
public class ShipData implements IShipData {
    /**
     * The {@link QueryableShipData} that manages this
     */
    private final transient ConcurrentUpdatableIndexedCollection<ShipData> owner;

    // region Data Fields

    /**
     * Physics information -- mutable but final. References to this <strong>should be guaranteed to
     * never change</strong> for the duration of a game.
     */
    private final ShipPhysicsData physicsData;

    private final ShipInertiaData inertiaData;

    /**
     * Do not use this for anything client side! Contains all of the non-air block positions on the ship.
     * This is used for generating AABBs and deconstructing the ship.
     */
    @PacketIgnore
    @Nullable
    @JsonSerialize(as = SmallBlockPosSetAABB.class)
    @JsonDeserialize(as = SmallBlockPosSetAABB.class)
    public IBlockPosSetAABB blockPositions;

    /**
     * Do not use this for anything client side! Contains all the positions of force producing blocks on the ship.
     */
    @PacketIgnore
    @Nullable
    @JsonSerialize(as = SmallBlockPosSet.class)
    @JsonDeserialize(as = SmallBlockPosSet.class)
    public IBlockPosSet activeForcePositions;

    private ShipTransform shipTransform;

    private ShipTransform prevTickShipTransform;

    private AxisAlignedBB shipBB;

    /**
     * Whether or not physics are enabled on this physo
     */
    private boolean physicsEnabled;

    public boolean dontSetSpawn;

    @Nullable
    public ShipEntityAttachment entityAttachment;

    @PacketIgnore
    public boolean entityCarrierDead;

    /** Serialized entity groups awaiting restoration on the server. */
    @PacketIgnore
    public List<byte[]> unloadedEntities = new ArrayList<>();

    @Nullable
    @JsonSerialize(as = Vector3d.class)
    @JsonDeserialize(as = Vector3d.class)
    public Vector3dc entityAttachmentPoint;

    @Nullable
    public AxisAlignedBB shipBounds;

    /**
     * The chunks claimed by this physo
     */
    private final VSChunkClaim chunkClaim;

    /**
     * This ships UUID
     */
    private final UUID uuid;

    /**
     * The (unique) name of the physo as displayed to players
     */
    private String name;

    /**
     * Assembly-time policy supplied by the creator. Predicates can capture addon state and must
     * never be persisted or sent to clients.
     */
    @PacketIgnore
    private transient ShipBlockBlacklist blockBlacklist;

    /**
     * World-space region consumed by the server assembly queue.
     * */
    @PacketIgnore
    @Nullable
    public transient AxisAlignedBB assemblyBounds;

    /**
     * Flag to emphasize the fact that when the ship was assembled, it was built with bounds
     * */
    @PacketIgnore
    public boolean builtWithBounds;

    // endregion

    private ShipData() {
        this.owner = null;
        this.physicsData = null;
        this.inertiaData = null;
        this.shipTransform = null;
        this.prevTickShipTransform = null;
        this.shipBB = null;
        this.physicsEnabled = false;
        this.chunkClaim = null;
        this.uuid = null;
        this.name = null;
        this.blockPositions = null;
        this.activeForcePositions = null;
        this.blockBlacklist = null;
    }

    private ShipData(
            ConcurrentUpdatableIndexedCollection<ShipData> owner,
            ShipPhysicsData physicsData, @Nonnull ShipInertiaData inertiaData,
            ShipTransform shipTransform, ShipTransform prevTickShipTransform, AxisAlignedBB shipBB,
            boolean physicsEnabled, VSChunkClaim chunkClaim, UUID uuid, String name,
            ShipBlockBlacklist blockBlacklist
    ) {
        this.owner = owner;
        this.physicsData = physicsData;
        this.inertiaData = Objects.requireNonNull(inertiaData, "inertiaData");
        this.shipTransform = Objects.requireNonNull(shipTransform, "shipTransform");
        this.prevTickShipTransform = Objects.requireNonNull(prevTickShipTransform, "prevTickShipTransform");
        this.shipBB = Objects.requireNonNull(shipBB, "shipBB");
        this.physicsEnabled = physicsEnabled;
        this.chunkClaim = Objects.requireNonNull(chunkClaim, "chunkClaim");
        this.uuid = Objects.requireNonNull(uuid, "uuid");
        this.name = Objects.requireNonNull(name, "name");
        this.blockBlacklist = Objects.requireNonNull(blockBlacklist, "blockBlacklist");

        this.blockPositions = new SmallBlockPosSetAABB(
                chunkClaim.getCenterPos().getXStart(), 0, chunkClaim.getCenterPos().getZStart(),
                4096, 1024, 4096
        );
        this.activeForcePositions = new SmallBlockPosSet(chunkClaim.getCenterPos().getXStart(), chunkClaim.getCenterPos().getZStart());
    }

    public static ShipData createData(ConcurrentUpdatableIndexedCollection<ShipData> owner,
        String name, VSChunkClaim chunkClaim, UUID shipID,
        ShipTransform shipTransform,
        AxisAlignedBB aabb) {

        return createData(
                owner, name, chunkClaim, shipID, shipTransform, aabb,
                ShipBlockBlacklist.airOnly()
        );
    }

    public static ShipData createData(ConcurrentUpdatableIndexedCollection<ShipData> owner,
        String name, VSChunkClaim chunkClaim, UUID shipID,
        ShipTransform shipTransform,
        AxisAlignedBB aabb, ShipBlockBlacklist blockBlacklist) {

        return new ShipData(owner, new ShipPhysicsData(new Vector3d(), new Vector3d()), new ShipInertiaData(), shipTransform, shipTransform, aabb,
            false, chunkClaim, shipID, name, blockBlacklist);
    }

    // region Setters

    public ShipData setName(String name) {
        this.name = name;
        owner.updateObjectIndices(this, NAME);
        return this;
    }

    public ShipPhysicsData getPhysicsData() {
        return physicsData;
    }

    public ShipInertiaData getInertiaData() {
        return inertiaData;
    }

    @Nullable
    public IBlockPosSetAABB getBlockPositions() {
        return this.blockPositions;
    }

    @Nullable
    public IBlockPosSet getActiveForcePositions() {
        return this.activeForcePositions;
    }

    public ShipTransform getShipTransform() {
        return shipTransform;
    }

    public void setShipTransform(ShipTransform shipTransform) {
        this.shipTransform = shipTransform;
    }

    public ShipTransform getPrevTickShipTransform() {
        return prevTickShipTransform;
    }

    public void setPrevTickShipTransform(ShipTransform prevTickShipTransform) {
        this.prevTickShipTransform = prevTickShipTransform;
    }

    @NotNull
    public AxisAlignedBB getShipBB() {
        if (this.shipBB == null) return new AxisAlignedBB(0, 0, 0, 0, 0, 0);
        return this.shipBB;
    }

    public void setShipBB(AxisAlignedBB shipBB) {
        this.shipBB = shipBB;
    }

    public boolean isPhysicsEnabled() {
        return physicsEnabled;
    }

    public void setPhysicsEnabled(boolean physicsEnabled) {
        this.physicsEnabled = physicsEnabled;
    }

    @NotNull
    public UUID getEntityPeggedToUUID() {
        if (this.entityAttachment == null) return new UUID(0, 0);
        return this.entityAttachment.entityUuid();
    }

    public boolean ignoresCollisionWith(@NotNull Entity entity) {
        return this.isPeggedTo(entity) || PhysicsStickController.isHolding(entity, this.getUuid());
    }

    public boolean isPeggedTo(@NotNull Entity entity) {
        if (this.entityAttachment == null) return false;
        for (Entity carrier = entity; carrier != null; carrier = carrier.getRidingEntity()) {
            if (this.entityAttachment.entityUuid().equals(carrier.getUniqueID())) return true;
        }
        return false;
    }

    public void onCarrierDeath(@NotNull UUID carrierId) {
        if (this.entityAttachment != null && this.entityAttachment.entityUuid().equals(carrierId)) {
            this.entityCarrierDead = true;
        }
    }

    public void detachFromEntity() {
        this.entityAttachment = null;
        this.entityAttachmentPoint = null;
        this.entityCarrierDead = false;
    }

    @NotNull
    public Vector3d getEntityAttachmentPoint() {
        if (this.entityAttachment != null && this.entityAttachmentPoint != null) {
            return new Vector3d(this.entityAttachmentPoint);
        }
        AxisAlignedBB bounds = this.shipBounds;
        if (bounds == null && this.blockPositions != null) {
            bounds = this.blockPositions.makeAABB();
            if (bounds != null) bounds = bounds.expand(1D, 1D, 1D);
        }
        Vector3d attachmentPoint;
        if (bounds == null) {
            BlockPos origin = this.chunkClaim.getRegionCenter();
            attachmentPoint = new Vector3d(origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D);
        }
        else {
            attachmentPoint = new Vector3d((bounds.minX + bounds.maxX) * 0.5D, bounds.minY,
                    (bounds.minZ + bounds.maxZ) * 0.5D);
        }
        if (this.entityAttachment != null) this.entityAttachmentPoint = new Vector3d(attachmentPoint);
        return attachmentPoint;
    }

    public VSChunkClaim getChunkClaim() {
        return chunkClaim;
    }

    @NotNull
    public UUID getUuid() {
        if (this.uuid == null) return new UUID(0, 0);
        return this.uuid;
    }

    @NotNull
    public String getName() {
        if (this.name == null) return "";
        return this.name;
    }

    @NotNull
    public ShipBlockBlacklist takeBlockBlacklist() {
        ShipBlockBlacklist blacklist = this.blockBlacklist;
        this.blockBlacklist = null;
        if (blacklist == null) return ShipBlockBlacklist.airOnly();
        return blacklist;
    }

    // endregion

    // region Attributes

    public static final Attribute<ShipData, String> NAME =
        nullableAttribute(ShipData.class, String.class, "name", ShipData::getName);
    public static final Attribute<ShipData, UUID> UUID =
        attribute(ShipData.class, UUID.class, "uuid", ShipData::getUuid);
    public static final Attribute<ShipData, Long> CHUNKS = new MultiValueAttribute<ShipData, Long>() {
        @Override
        public Set<Long> getValues(ShipData physo, QueryOptions queryOptions) {
            return physo.getChunkClaim().getClaimedChunks();
        }
    };

    // endregion

    //-----extra IShipData boilerplate-----
    @NotNull
    public Vector3dc getLinearVelocity() {
        if (this.physicsData == null) return new Vector3d();
        return new Vector3d(this.physicsData.getLinearVelocity());
    }

    @NotNull
    public Vector3dc getAngularVelocity() {
        if (this.physicsData == null) return new Vector3d(0, 0, 0);
        return new Vector3d(this.physicsData.getAngularVelocity());
    }

    @NotNull
    public Vector3dc getCenterOfMass() {
        if (this.inertiaData == null) return new Vector3d(0, 0, 0);
        return new Vector3d(this.inertiaData.getGameTickCenterOfMass());
    }

    public double getMass() {
        if (this.inertiaData == null) return 0D;
        return this.inertiaData.getGameTickMass();
    }

    @NotNull
    public Set<BlockPos> getBlockPositionSet() {
        if (this.blockPositions == null) return Set.of();
        return Set.copyOf(this.blockPositions);
    }
}
