package org.valkyrienskies.mod.common.capability.entity_ship_draggable;

import net.minecraft.entity.Entity;
import org.jetbrains.annotations.NotNull;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;
import org.valkyrienskies.mod.common.ships.ShipData;
import org.valkyrienskies.mod.common.ships.entity_interaction.EntityDraggable;

import java.util.UUID;

public class ImplCapabilityEntityShipDraggable implements IEntityShipDraggable {
    @Nullable
    private ShipData lastTouchedShip;
    private int ticksSinceTouchedShip;
    private int ticksPartOfGround;
    @NotNull
    private Vector3dc addedLinearVelocity = new Vector3d();
    private double addedYawVelocity;
    @Nullable
    private UUID pendingShipId;
    @Nullable
    private Vector3dc pendingShipLocalPosition;
    private boolean pendingShipTeleport;
    private long airPocketExpires;
    @Nullable
    private Entity owner;
    @Nullable
    private EntityDraggable dragger;
    @Nullable
    private ShipLocalEntityMovementData shipLocalMovementData;
    @Nullable
    private Vector3dc renderRelativeMovement;

    //---ship contact info---
    @Override
    @Nullable
    public ShipData getLastTouchedShip() {
        return this.lastTouchedShip;
    }

    @Override
    public void setLastTouchedShip(@Nullable ShipData lastTouchedShip) {
        this.lastTouchedShip = lastTouchedShip;
        if (lastTouchedShip != null) scheduleMovement();
    }

    @Override
    public int getTicksSinceTouchedShip() {
        return this.ticksSinceTouchedShip;
    }

    @Override
    public void setTicksSinceTouchedShip(int value) {
        this.ticksSinceTouchedShip = value;
    }

    @Override
    public int getTicksPartOfGround() {
        return this.ticksPartOfGround;
    }

    @Override
    public void setTicksPartOfGround(int value) {
        this.ticksPartOfGround = value;
    }

    @Override
    @NotNull
    public Vector3dc getAddedLinearVelocity() {
        return this.addedLinearVelocity;
    }

    @Override
    public void setAddedLinearVelocity(@NotNull Vector3dc vector) {
        this.addedLinearVelocity = vector;
    }

    @Override
    public double getAddedYawVelocity() {
        return this.addedYawVelocity;
    }

    @Override
    public void setAddedYawVelocity(double value) {
        this.addedYawVelocity = value;
    }

    //---position restored after loading---
    @Override
    @Nullable
    public UUID getPendingShipId() {
        return this.pendingShipId;
    }

    @Override
    @Nullable
    public Vector3dc getPendingShipLocalPosition() {
        return this.pendingShipLocalPosition;
    }

    @Override
    public void setPendingShipPosition(@Nullable UUID shipId, @Nullable Vector3dc localPosition, boolean isTeleport) {
        this.pendingShipId = shipId;
        this.pendingShipLocalPosition = localPosition == null ? null : new Vector3d(localPosition);
        this.pendingShipTeleport = isTeleport;
        if (shipId != null) scheduleMovement();
    }

    @Override
    public void clearPendingShipPosition() {
        this.pendingShipId = null;
        this.pendingShipLocalPosition = null;
        this.pendingShipTeleport = false;
    }

    @Override
    public boolean isPendingShipTeleport() {
        return this.pendingShipTeleport;
    }

    //---server-controlled movement in ship coordinates---
    @Override
    @Nullable
    public ShipLocalEntityMovementData getShipLocalMovementData() {
        return this.shipLocalMovementData;
    }

    @Override
    @NotNull
    public ShipLocalEntityMovementData getOrCreateShipLocalMovementData() {
        scheduleMovement();
        if (this.shipLocalMovementData == null) {
            this.shipLocalMovementData = new ShipLocalEntityMovementData();
        }
        return this.shipLocalMovementData;
    }

    @Override
    @Nullable
    public Vector3dc getRenderRelativeMovement() {
        return this.renderRelativeMovement;
    }

    @Override
    public void setRenderRelativeMovement(@Nullable Vector3dc movement) {
        this.renderRelativeMovement = movement;
    }

    //---other stuff---
    @Override
    public boolean getInAirPocket() {
        return this.airPocketExpires > (this.dragger == null ? 0L : this.dragger.getTick());
    }

    @Override
    public void setTicksAirPocket(int ticksInAirPocket) {
        long now = this.dragger == null ? 0L : this.dragger.getTick();
        this.airPocketExpires = now + ticksInAirPocket;
    }

    public void bind(@Nullable Entity owner, @Nullable EntityDraggable dragger) {
        this.owner = owner;
        this.dragger = dragger;
        this.airPocketExpires = 0;
    }

    private void scheduleMovement() {
        if (this.dragger != null && this.owner != null) this.dragger.track(this.owner);
    }
}
