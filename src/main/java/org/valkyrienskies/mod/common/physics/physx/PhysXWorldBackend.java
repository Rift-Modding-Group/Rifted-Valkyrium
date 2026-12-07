package org.valkyrienskies.mod.common.physics.physx;

import net.minecraft.world.World;
import gnu.trove.map.TObjectIntMap;
import gnu.trove.map.hash.TObjectIntHashMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.valkyrienskies.mod.common.config.VSConfig;
import org.valkyrienskies.mod.common.physics.BlockSection;
import org.valkyrienskies.mod.common.physics.BlockSectionList;
import org.valkyrienskies.mod.common.physics.physx.collision.AbstractPhysXCollisionObject;
import org.valkyrienskies.mod.common.physics.physx.collision.PhysXBlockBreakingHandler;
import org.valkyrienskies.mod.common.physics.physx.collision.PhysXBlockSectionBody;
import org.valkyrienskies.mod.common.physics.physx.collision.PhysXShipBody;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import physx.PxTopLevelFunctions;
import physx.common.PxVec3;
import physx.physics.*;

import java.util.*;
import java.util.function.Consumer;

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
    //well
    private final Queue<CollisionEvent> pendingCollisionEvents = new ArrayDeque<>();
    //collision events, currently only has the one for breaking blocks via config, but can be expanded w api (its a wip tho)
    private final List<Consumer<CollisionEvent>> collisionListeners = new ArrayList<>();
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
        this.collisionCallback = new CollisionCallback();
        sceneDesc.setSimulationEventCallback(this.collisionCallback);
        this.scene = this.physics.createScene(sceneDesc);
        this.scene.setFlag(PxSceneFlagEnum.eENABLE_CCD, true);
        this.scene.setFlag(PxSceneFlagEnum.eENABLE_STABILIZATION, true);

        //init ship/terrain collision listener
        this.collisionListeners.add(new PhysXBlockBreakingHandler());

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
        this.dispatchCollisionEvents();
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

    //todo: expose this somehow to RV API as event so that ppl can make their own collision events
    public synchronized void addCollisionListener(Consumer<CollisionEvent> listener) {
        this.collisionListeners.add(listener);
    }

    private void dispatchCollisionEvents() {
        List<Consumer<CollisionEvent>> listeners = new ArrayList<>(this.collisionListeners);

        CollisionEvent event;
        while ((event = this.pendingCollisionEvents.poll()) != null) {
            for (Consumer<CollisionEvent> listener : listeners) {
                try {
                    listener.accept(event);
                }
                catch (Exception e) {
                    e.printStackTrace();
                }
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
        this.collisionListeners.clear();
        for (PxMaterial material : this.materials.values()) material.release();
        this.materials.clear();
        this.scene.release();
        this.collisionCallback.destroy();
        this.runtime.release();
    }

    @Nullable
    private AbstractPhysXCollisionObject<?> getCollisionObject(@NotNull PxActor actor) {
        AbstractPhysXCollisionObject.Identifier identifier = AbstractPhysXCollisionObject.getIdentifier(actor);
        if (identifier == null) return null;
        return this.collisionObjects.get(identifier);
    }

    /**
     * Hold info about 2 physics objects that collide w each other
     * */
    public record CollisionEvent(
            AbstractPhysXCollisionObject.Identifier first,
            AbstractPhysXCollisionObject.Identifier second,
            @Nullable BlockSection.BlockData firstBlock,
            @Nullable BlockSection.BlockData secondBlock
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

                this.queueCollision(actorA, actorB, pair.getShapes(0), pair.getShapes(1));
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

                this.queueCollision(pair.getTriggerActor(), pair.getOtherActor(), pair.getTriggerShape(), null);
            }
        }

        private void queueCollision(PxActor actorA, PxActor actorB, @Nullable PxShape shapeA, @Nullable PxShape shapeB) {
            if (actorA == null || actorB == null) return;

            AbstractPhysXCollisionObject.Identifier identifierA = AbstractPhysXCollisionObject.getIdentifier(actorA);
            AbstractPhysXCollisionObject.Identifier identifierB = AbstractPhysXCollisionObject.getIdentifier(actorB);
            if (identifierA == null || identifierB == null) return;

            BlockSection.BlockData blockA = null;
            BlockSection.BlockData blockB = null;

            if (identifierA instanceof PhysXBlockSectionBody.Identifier && shapeA != null) {
                blockA = PhysXBlockSectionBody.getBreakableBlock(shapeA);
            }
            if (identifierB instanceof PhysXBlockSectionBody.Identifier && shapeB != null) {
                blockB = PhysXBlockSectionBody.getBreakableBlock(shapeB);
            }

            PhysXWorldBackend.this.pendingCollisionEvents.add(new CollisionEvent(identifierA, identifierB, blockA, blockB));
        }
    }
}
