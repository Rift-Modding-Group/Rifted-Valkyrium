package org.valkyrienskies.mod.common.ships.ship_transform;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import net.minecraft.entity.Entity;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.jetbrains.annotations.NotNull;
import org.joml.Matrix3d;
import org.joml.Matrix3dc;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.mod.common.util.JOML;
import org.valkyrienskies.mod.common.util.ValkyrienNBTUtils;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.TransformType;

import javax.annotation.concurrent.Immutable;
import java.util.Objects;

/**
 * Immutable wrapper around the rotation matrices used by ships. The immutability is extremely
 * important to enforce for preventing multi-threaded access issues. All access to the internal
 * arrays is blocked to guarantee nothing goes wrong.
 * <p>
 * Used to transform vectors between the global coordinate system, and the subspace (ship)
 * coordinate system. TODO: Move this to VS API.
 *
 * @author thebest108
 */
@Immutable
public class ShipTransform {
    /**
     * A transformation matrix used to convert 'subspace' coordinates into 'global' coordinates.
     */
    @JsonDeserialize(as = Matrix4d.class)
    private final Matrix4dc subspaceToGlobal;
    /**
     * A transformation matrix used to convert 'global' coordinates into 'subspace coordinates'
     */
    @JsonDeserialize(as = Matrix4d.class)
    private final Matrix4dc globalToSubspace;

    private final double posX, posY, posZ;
    private final Vector3dc centerCoord;

    private ShipTransform() {
        this.subspaceToGlobal = null;
        this.globalToSubspace = null;
        this.posX = 0;
        this.posY = 0;
        this.posZ = 0;
        this.centerCoord = null;
    }

    public ShipTransform(
            Matrix4dc subspaceToGlobal, Matrix4dc globalToSubspace, double posX,
            double posY, double posZ, Vector3dc centerCoord
    ) {
        this.subspaceToGlobal = Objects.requireNonNull(subspaceToGlobal, "subspaceToGlobal");
        this.globalToSubspace = Objects.requireNonNull(globalToSubspace, "globalToSubspace");
        this.posX = posX;
        this.posY = posY;
        this.posZ = posZ;
        this.centerCoord = Objects.requireNonNull(centerCoord, "centerCoord");
    }

    public ShipTransform(Vector3dc position, Vector3dc centerCoord) {
        this(position.x(), position.y(), position.z(), new Quaterniond(), centerCoord);
    }

    public ShipTransform(Vector3dc position, Quaterniondc rotation, Vector3dc centerCoord) {
        this(position.x(), position.y(), position.z(), rotation, centerCoord);
    }

    public ShipTransform(double posX, double posY, double posZ, Quaterniondc rotation, Vector3dc centerCoord) {
        this.posX = posX;
        this.posY = posY;
        this.posZ = posZ;
        this.centerCoord = centerCoord;

        this.subspaceToGlobal = new Matrix4d()
            // Finally we translate the coordinates to where they are in the world.
            .translate(posX, posY, posZ)
            // Then we rotate about the coordinate origin based on the pitch/yaw/roll.
            .rotate(rotation)
            // First translate the block coordinates to coordinates where center of mass is <0,0,0>
            // E.g., move the coordinate origin to <0,0,0>
            .translate(-centerCoord.x(), -centerCoord.y(), -centerCoord.z());

        this.globalToSubspace = subspaceToGlobal.invert(new Matrix4d());
    }

    public BlockPos getShipPositionBlockPos() {
        return new BlockPos(this.getPosX(), this.getPosY(), this.getPosZ());
    }

    public Vec3d getShipPositionVec3d() {
        return new Vec3d(this.getPosX(), this.getPosY(), this.getPosZ());
    }

    public static Matrix4d createTransform(ShipTransform prev, ShipTransform current) {
        return current.subspaceToGlobal.mul(prev.globalToSubspace, new Matrix4d());
    }

    /**
     * Better than {@link #transformPosition(Vector3d, TransformType)}
     */
    public Vector3d transformPositionNew(@NotNull Vector3d position, @NotNull TransformType transformType) {
        transformPosition(position, transformType);
        return position;
    }

    /**
     * Better than {@link #transformDirection(Vector3d, TransformType)}
     */
    public Vector3d transformDirectionNew(Vector3d direction, TransformType transformType) {
        return getTransformMatrix(transformType).transformDirection(direction);
    }

    public void transformPosition(@NotNull Vector3d position, @NotNull TransformType transformType) {
        Matrix4dc rotation = getTransformMatrix(transformType);
        double x;
        double y;
        double z;
        double originX;
        double originY;
        double originZ;
        if (transformType == TransformType.SUBSPACE_TO_GLOBAL) {
            x = position.x - this.centerCoord.x();
            y = position.y - this.centerCoord.y();
            z = position.z - this.centerCoord.z();
            originX = this.posX;
            originY = this.posY;
            originZ = this.posZ;
        }
        else {
            x = position.x - this.posX;
            y = position.y - this.posY;
            z = position.z - this.posZ;
            originX = this.centerCoord.x();
            originY = this.centerCoord.y();
            originZ = this.centerCoord.z();
        }
        // Rotate offsets around the ship's center before adding the destination origin.
        position.set(
            Math.fma(rotation.m00(), x, Math.fma(rotation.m10(), y, rotation.m20() * z)) + originX,
            Math.fma(rotation.m01(), x, Math.fma(rotation.m11(), y, rotation.m21() * z)) + originY,
            Math.fma(rotation.m02(), x, Math.fma(rotation.m12(), y, rotation.m22() * z)) + originZ
        );
    }

    public void transformDirection(Vector3d direction, TransformType transformType) {
        getTransformMatrix(transformType).transformDirection(direction);
    }

    public Vec3d transform(Vec3d vec3d, TransformType transformType) {
        Vector3d vec3dAsVector = JOML.convert(vec3d);
        transformPosition(vec3dAsVector, transformType);
        return JOML.toMinecraft(vec3dAsVector);
    }

    public Vec3d rotate(Vec3d vec3d, TransformType transformType) {
        Vector3d vec3dAsVector = new Vector3d(vec3d.x, vec3d.y, vec3d.z);
        transformDirection(vec3dAsVector, transformType);
        return new Vec3d(vec3dAsVector.x, vec3dAsVector.y, vec3dAsVector.z);
    }

    public BlockPos transform(BlockPos pos, TransformType transformType) {
        Vector3d blockPosAsVector = new Vector3d(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5);
        transformPosition(blockPosAsVector, transformType);
        return new BlockPos(blockPosAsVector.x - .5D, blockPosAsVector.y - .5D,
            blockPosAsVector.z - .5D);
    }

    public Quaterniond rotationQuaternion(TransformType transformType) {
        return getTransformMatrix(transformType).getNormalizedRotation(new Quaterniond());
    }

    public void writeToNBT(NBTTagCompound compound, String name) {
        compound.setByteArray(name,
            ValkyrienNBTUtils.toByteArray(subspaceToGlobal.get(new double[16])));
    }

    /**
     * Creates a standard 3x3 rotation matrix for this transform and the given transform type.
     */
    public Matrix3dc createRotationMatrix(TransformType transformType) {
        return getTransformMatrix(transformType).get3x3(new Matrix3d());
    }

    /**
     * <p>
     * Returns the same matrix this object has (not a copy). For that reason please <b>DO NOT CAST
     * THIS</b> to Matrix4d. Doing so would violate the contract that the internal transform never
     * changes, so DO NOT DO IT! You would be worse than Thanos! You wouldn't break half the mod,
     * you would break EVERYTHING. Your computer would explode, your house would burn down, your dog
     * will die, you'll be exiled from your home country, and your parents will disown you. Even if
     * you so much as think about casting this back to a Matrix4d you'll likely get struck by an
     * asteroid. You've been warned.
     * </p>
     *
     * <p>
     * If you are 100% sure about what transformation you want to apply, you can use
     * {@link getSubspaceToGlobal()} or {@link getGlobalToSubspace()}
     * </p>
     */
    public Matrix4dc getTransformMatrix(@NotNull TransformType transformType) {
        return switch (transformType) {
            case SUBSPACE_TO_GLOBAL -> this.subspaceToGlobal;
            case GLOBAL_TO_SUBSPACE -> this.globalToSubspace;
        };
    }

    public void transform(final Entity player, final TransformType globalToSubspace, final boolean transformEntityBoundingBox) {
        ValkyrienUtils.transformEntity(this.getTransformMatrix(globalToSubspace), player, transformEntityBoundingBox);
    }

    /**
     * A matrix for converting subspace coords to global coords
     * */
    public Matrix4dc getSubspaceToGlobal() {
        return this.subspaceToGlobal;
    }

    /**
     * A matrix for converting global coords to subspace coords
     * */
    public Matrix4dc getGlobalToSubspace() {
        return this.globalToSubspace;
    }

    public double getPosX() {
        return this.posX;
    }

    public double getPosY() {
        return this.posY;
    }

    public double getPosZ() {
        return this.posZ;
    }

    public Vector3dc getCenterCoord() {
        return this.centerCoord;
    }
}
