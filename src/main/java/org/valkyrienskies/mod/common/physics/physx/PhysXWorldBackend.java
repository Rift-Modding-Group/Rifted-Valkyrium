package org.valkyrienskies.mod.common.physics.physx;

import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import gnu.trove.map.TObjectIntMap;
import gnu.trove.map.hash.TObjectIntHashMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.valkyrienskies.mod.common.config.VSConfig;
import org.valkyrienskies.mod.common.physics.BlockSection;
import org.valkyrienskies.mod.common.physics.BlockSectionList;
import org.valkyrienskies.mod.common.physics.PhysicsUtils;
import org.valkyrienskies.mod.common.physics.physx.collision.AbstractPhysXCollisionObject;
import org.valkyrienskies.mod.common.physics.physx.collision.PhysXCollisionHandler;
import org.valkyrienskies.mod.common.physics.physx.collision.PhysXBlockSectionBody;
import org.valkyrienskies.mod.common.physics.physx.collision.PhysXShipBody;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import physx.PxTopLevelFunctions;
import physx.common.PxVec3;
import physx.physics.*;
import physx.support.PxArray_PxContactPairPoint;

import java.util.*;

/**
 * One PhysX scene for a loaded Minecraft dimension.
 * VS ship blocks remain in their shipyard chunks. This backend creates projected
 * PhysX actors for those ships and for nearby blocks, liquids, and entities.
 */
public class PhysXWorldBackend {
    @NotNull
    private final PhysXRuntime runtime;
    @NotNull
    public final PxPhysics physics;
    @NotNull
    public final PxScene scene;
    //common physX materials for each collision object
    @NotNull
    private final EnumMap<PhysXActor, PxMaterial> materials = new EnumMap<>(PhysXActor.class);
    //list of collision objects in the entire world
    @NotNull
    private final Map<AbstractPhysXCollisionObject.Identifier, AbstractPhysXCollisionObject<?>> collisionObjects = new HashMap<>();
    //separate list of block section objects with liquids to deal with ship buoyancy
    @NotNull
    private final List<PhysXBlockSectionBody> blockSectionsWithLiquids = new ArrayList<>();
    //helper to track last sync generation each collision object was seen in, so stale collision objects can be released
    private final TObjectIntMap<AbstractPhysXCollisionObject.Identifier> collisionObjectSyncGenerations = new TObjectIntHashMap<>();
    private final Queue<CollisionEvent> pendingCollisionEvents = new ArrayDeque<>();
    private final PhysXCollisionHandler collisionHandler = new PhysXCollisionHandler();
    private final PxArray_PxContactPairPoint contactBuffer;
    private final PxSimulationEventCallbackImpl collisionCallback;

    //current sync generation
    private int syncGeneration;
    private boolean closed;

    public PhysXWorldBackend() {
        this.runtime = PhysXRuntime.acquire();
        this.physics = this.runtime.physics;

        //init gravity
        PxVec3 gravityVec = new PxVec3(
            (float) VSConfig.gravityVecX,
            VSConfig.doGravity ? (float) VSConfig.gravityVecY : 0f,
            (float) VSConfig.gravityVecZ
        );

        //init scene
        PxSceneDesc sceneDesc = new PxSceneDesc(this.runtime.tolerances);
        sceneDesc.setGravity(gravityVec);
        sceneDesc.setCpuDispatcher(this.runtime.cpuDispatcher);
        sceneDesc.setFilterShader(PxTopLevelFunctions.DefaultFilterShader());
        this.contactBuffer = new PxArray_PxContactPairPoint(1);
        this.collisionCallback = new CollisionCallback();
        sceneDesc.setSimulationEventCallback(this.collisionCallback);
        this.scene = this.physics.createScene(sceneDesc);
        this.scene.setFlag(PxSceneFlagEnum.eENABLE_CCD, true);
        this.scene.setFlag(PxSceneFlagEnum.eENABLE_STABILIZATION, true);

        //init materials
        for (PhysXActor actor : PhysXActor.values()) {
            this.materials.put(actor, actor.createMaterial(this.physics));
        }

        //destroy temp variables
        gravityVec.destroy();
        sceneDesc.destroy();
    }

    /**
     * This is for updating the backend (and all physics stuff) from VSWorldPhysicsLoop.
     * */
    public synchronized void update(World hostWorld, Collection<PhysicsObject> loadedShips, double timeStep) {
        if (this.closed) return;

        Map<PhysicsObject, BlockSectionList.CollisionSnapshot> terrainSnapshots = this.syncCollisionObjects(loadedShips);
        this.updateShipsBeforeSimulation(hostWorld, timeStep, terrainSnapshots);

        if (this.scene.simulate((float) timeStep)) this.scene.fetchResults(true);

        this.updateShipsAfterSimulation();
        CollisionEvent event;
        while ((event = this.pendingCollisionEvents.poll()) != null) {
            if (hostWorld instanceof WorldServer world) this.collisionHandler.accept(world, event);
        }
    }

    /**
     * For updating list of collision objects from the world. These objects
     * get auto added to the scene in their constructor btw.
     * */
    @NotNull
    private Map<PhysicsObject, BlockSectionList.CollisionSnapshot> syncCollisionObjects(Collection<PhysicsObject> loadedShips) {
        this.advanceSyncGeneration();
        Map<PhysicsObject, BlockSectionList.CollisionSnapshot> terrainSnapshots = new IdentityHashMap<>();

        //-----keep collision objects for every loaded ship-----
        for (PhysicsObject ship : loadedShips) {
            BlockSectionList.CollisionSnapshot terrainSnapshot = ship.getPhysicsCollideWith().getCollisionSnapshot();
            terrainSnapshots.put(ship, terrainSnapshot);
            //---ship objects---
            PhysXShipBody.Identifier shipIdentifier = new PhysXShipBody.Identifier(ship);
            this.markCollisionObjectSynced(shipIdentifier);
            AbstractPhysXCollisionObject<?> shipCollisionObject = this.collisionObjects.get(shipIdentifier);
            //add if no ship body
            if (shipCollisionObject == null) {
                PhysXShipBody shipBody = new PhysXShipBody(shipIdentifier, this.physics, this.scene, this.getMaterial(PhysXActor.SHIP), ship);
                this.addCollisionObject(shipBody);
            }
            //update ship reference if there is
            else ((PhysXShipBody) shipCollisionObject).updateShipReference(ship);

            // Install contacts from the same completed snapshot used to authorize movement.
            if (terrainSnapshot.range() == null) continue;

            //---defining block and entity stuff---
            List<BlockSection> blockSections = terrainSnapshot.blockSections();

            //---block section objects---
            for (BlockSection blockSection : blockSections) {
                PhysXBlockSectionBody.Identifier sectionIdentifier = new PhysXBlockSectionBody.Identifier(
                        blockSection.world(),
                        blockSection.sectionX(),
                        blockSection.sectionY(),
                        blockSection.sectionZ(),
                        blockSection.contentsHash()
                );
                this.markCollisionObjectSynced(sectionIdentifier);
                if (this.collisionObjects.get(sectionIdentifier) == null) {
                    PhysXBlockSectionBody sectionCollider = new PhysXBlockSectionBody(
                            sectionIdentifier,
                            this.physics,
                            this.scene,
                            blockSection.world(),
                            this.getMaterial(PhysXActor.SOLID),
                            blockSection.blocks()
                    );
                    this.addCollisionObject(sectionCollider);
                }
            }
        }

        //-----remove collision objects we do not care about anymore-----
        Iterator<Map.Entry<AbstractPhysXCollisionObject.Identifier, AbstractPhysXCollisionObject<?>>> iterator = this.collisionObjects.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<AbstractPhysXCollisionObject.Identifier, AbstractPhysXCollisionObject<?>> entry = iterator.next();
            AbstractPhysXCollisionObject.Identifier identifier = entry.getKey();
            if (this.collisionObjectSyncGenerations.get(identifier) == this.syncGeneration) continue;

            AbstractPhysXCollisionObject<?> collisionObject = entry.getValue();
            collisionObject.release();
            iterator.remove();
            this.collisionObjectSyncGenerations.remove(identifier);
        }

        //-----rebuild list of block sections with liquids-----
        this.blockSectionsWithLiquids.clear();
        for (AbstractPhysXCollisionObject<?> collisionObject : this.collisionObjects.values()) {
            if (!(collisionObject instanceof PhysXBlockSectionBody blockSectionObject)) continue;
            if (blockSectionObject.hasLiquidBlocks()) this.blockSectionsWithLiquids.add(blockSectionObject);
        }
        return terrainSnapshots;
    }

    private void addCollisionObject(AbstractPhysXCollisionObject<?> collisionObject) {
        this.collisionObjects.put(collisionObject.getIdentifier(), collisionObject);
        this.markCollisionObjectSynced(collisionObject.getIdentifier());
    }

    private void markCollisionObjectSynced(AbstractPhysXCollisionObject.Identifier identifier) {
        this.collisionObjectSyncGenerations.put(identifier, this.syncGeneration);
    }

    @NotNull
    private PxMaterial getMaterial(@NotNull PhysXActor material) {
        PxMaterial pxMaterial = this.materials.get(material);
        if (pxMaterial == null) {
            throw new IllegalStateException("Missing PhysX material " + material);
        }
        return pxMaterial;
    }

    /**
     * Starts a new collision-object sync pass. Objects touched during the pass are
     * marked with the new generation; anything still carrying an older generation
     * after the pass is stale and will be released from the PhysX scene.
     * If the int counter wraps to zero, discard all old marks and restart at one,
     * since zero is the map's default value for identifiers that were never marked.
     */
    private void advanceSyncGeneration() {
        this.syncGeneration++;
        if (this.syncGeneration != 0) return;

        this.collisionObjectSyncGenerations.clear();
        this.syncGeneration = 1;
    }

    /**
     * Do I have to explain what this shit does?
     * */
    private void updateShipsBeforeSimulation(World hostWorld, double timeStep, Map<PhysicsObject, BlockSectionList.CollisionSnapshot> terrainSnapshots) {
        for (AbstractPhysXCollisionObject<?> collisionObject : new ArrayList<>(this.collisionObjects.values())) {
            if (!(collisionObject instanceof PhysXShipBody shipBody)) continue;
            try {
                shipBody.updateBeforeSimulation(hostWorld, this.blockSectionsWithLiquids, timeStep, terrainSnapshots.get(shipBody.getShip()));
            }
            catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    /**
     * e
     * */
    private void updateShipsAfterSimulation() {
        for (AbstractPhysXCollisionObject<?> collisionObject : new ArrayList<>(this.collisionObjects.values())) {
            if (!(collisionObject instanceof PhysXShipBody shipBody)) continue;
            try {
                shipBody.updateAfterSimulation();
            }
            catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    /**
     * To free up some memory, physics related stuff must be stopped
     * when the dimension using this backend is no longer loaded.
     * */
    public synchronized void close() {
        if (this.closed) return;
        this.closed = true;

        for (AbstractPhysXCollisionObject<?> collisionObject : this.collisionObjects.values()) {
            collisionObject.release();
        }
        this.collisionObjects.clear();
        this.blockSectionsWithLiquids.clear();
        this.collisionObjectSyncGenerations.clear();
        this.pendingCollisionEvents.clear();
        this.contactBuffer.destroy();
        for (PxMaterial material : this.materials.values()) material.release();
        this.materials.clear();
        this.scene.release();
        this.collisionCallback.destroy();
        this.runtime.release();
    }

    public record CollisionEvent(
            @NotNull PhysXShipBody.Identifier ship,
            @NotNull AbstractPhysXCollisionObject.Identifier other,
            @Nullable BlockSection.BlockData breakableBlock,
            @Nullable BlockSection.BlockData liquidBlock,
            @Nullable Vec3d contactPoint
    ) {}

    private class CollisionCallback extends PxSimulationEventCallbackImpl {
        @Override
        public void onContact(PxContactPairHeader pairHeader, PxContactPair pairs, int nbPairs) {
            if (pairs == null || nbPairs == 0) return;

            if (pairHeader.getFlags().isSet(PxContactPairHeaderFlagEnum.eREMOVED_ACTOR_0)
                    || pairHeader.getFlags().isSet(PxContactPairHeaderFlagEnum.eREMOVED_ACTOR_1)
            ) {
                return;
            }

            PxActor actorA = pairHeader.getActors(0);
            PxActor actorB = pairHeader.getActors(1);

            for (int i = 0; i < nbPairs; i++) {
                PxContactPair pair = PxContactPair.arrayGet(pairs.getAddress(), i);

                if (pair.getFlags().isSet(PxContactPairFlagEnum.eREMOVED_SHAPE_0)
                        || pair.getFlags().isSet(PxContactPairFlagEnum.eREMOVED_SHAPE_1)
                ) {
                    continue;
                }

                if (!pair.getEvents().isSet(PxPairFlagEnum.eNOTIFY_TOUCH_FOUND)) {
                    continue;
                }

                Vec3d contactPoint = null;
                PxContactPairPoint point = PhysXWorldBackend.this.contactBuffer.begin();
                if (pair.extractContacts(point, 1) > 0) {
                    PxVec3 pos = point.getPosition();
                    contactPoint = new Vec3d(pos.getX(), pos.getY(), pos.getZ());
                }
                this.queueCollision(actorA, actorB, pair.getShapes(0), pair.getShapes(1), contactPoint);
            }
        }

        @Override
        public void onTrigger(PxTriggerPair pairs, int count) {
            if (pairs == null || count == 0) return;

            for (int i = 0; i < count; i++) {
                PxTriggerPair pair = PxTriggerPair.arrayGet(pairs.getAddress(), i);

                if (pair.getFlags().isSet(PxTriggerPairFlagEnum.eREMOVED_SHAPE_TRIGGER)
                        || pair.getFlags().isSet(PxTriggerPairFlagEnum.eREMOVED_SHAPE_OTHER)
                ) {
                    continue;
                }

                if (pair.getStatus() != PxPairFlagEnum.eNOTIFY_TOUCH_FOUND) {
                    continue;
                }

                this.queueCollision(pair.getTriggerActor(), pair.getOtherActor(), pair.getTriggerShape(), null, null);
            }
        }

        private void queueCollision(PxActor actorA, PxActor actorB, @Nullable PxShape shapeA,
                                    @Nullable PxShape shapeB, @Nullable Vec3d contactPoint) {
            if (actorA == null || actorB == null) return;

            AbstractPhysXCollisionObject.Identifier first = AbstractPhysXCollisionObject.getIdentifier(actorA);
            AbstractPhysXCollisionObject.Identifier second = AbstractPhysXCollisionObject.getIdentifier(actorB);
            if (first instanceof PhysXBlockSectionBody.Identifier terrain) {
                first = second;
                second = terrain;
                shapeB = shapeA;
            }
            if (!(first instanceof PhysXShipBody.Identifier ship) || second == null) return;

            BlockSection.BlockData block = null;
            BlockSection.BlockData liquidBlock = null;
            if (second instanceof PhysXBlockSectionBody.Identifier && shapeB != null) {
                BlockSection.BlockData shapeData = PhysXBlockSectionBody.getBreakableBlock(shapeB);
                if (shapeData != null) {
                    if (shapeData.liquid()) {
                        liquidBlock = shapeData;
                        if (PhysicsUtils.isShipBreakableBlock(shapeData.state())) block = shapeData;
                    }
                    else {
                        block = shapeData;
                    }
                }
            }
            PhysXWorldBackend.this.pendingCollisionEvents.add(new CollisionEvent(ship, second, block, liquidBlock, contactPoint));
        }
    }
}
