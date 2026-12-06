package org.valkyrienskies.mod.common;

import bl4ckscor3.mod.sit.EntitySit;
import com.google.common.collect.ImmutableList;
import com.mrcrayfish.furniture.entity.EntitySeat;
import net.geforcemods.securitycraft.entity.camera.SecurityCamera;
import net.minecraft.block.Block;
import net.minecraft.command.ServerCommandManager;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.EntityLeashKnot;
import net.minecraft.entity.item.*;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.ShapedRecipes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.crafting.CraftingHelper;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.Mod.EventHandler;
import net.minecraftforge.fml.common.Mod.Instance;
import net.minecraftforge.fml.common.SidedProxy;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLLoadCompleteEvent;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.event.FMLStateEvent;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.fml.relauncher.Side;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.valkyrienskies.mod.client.gui.TabRiftedValkyriumDebug;
import org.valkyrienskies.mod.common.annotation.LegacyContent;
import org.valkyrienskies.mod.client.gui.TabValkyrienSkies;
import org.valkyrienskies.mod.common.block.BlockBoatChair;
import org.valkyrienskies.mod.common.block.BlockCaptainsChair;
import org.valkyrienskies.mod.common.block.BlockPassengerChair;
import org.valkyrienskies.mod.common.block.BlockWaterPump;
import org.valkyrienskies.mod.common.capability.VSCapabilityRegistry;
import org.valkyrienskies.mod.common.command.MainCommand;
import org.valkyrienskies.mod.common.command.config.VSConfigCommand;
import org.valkyrienskies.mod.common.config.VSConfig;
import org.valkyrienskies.mod.common.compat.LocksCompat;
import org.valkyrienskies.mod.common.compat.MalisisCoreCompat;
import org.valkyrienskies.mod.common.compat.FluidloggedAPICompat;
import org.valkyrienskies.mod.common.compat.FairyLightsCompat;
import org.valkyrienskies.mod.common.compat.SecurityCraftCompat;
import org.valkyrienskies.mod.common.item.ItemShipAssemblerStick;
import org.valkyrienskies.mod.common.item.ItemShipSizeLockStick;
import org.valkyrienskies.mod.common.item.ItemPhysicsStick;
import org.valkyrienskies.mod.common.item.ItemShipTracker;
import org.valkyrienskies.mod.common.item.ItemEntityShipLinkerStick;
import org.valkyrienskies.mod.common.network.MessageEntityShipMovement;
import org.valkyrienskies.mod.common.network.MessageShipBedRespawn;
import org.valkyrienskies.mod.common.network.MessageMalisisChunkBlockRegistrations;
import org.valkyrienskies.mod.common.network.MessageOarShip;
import org.valkyrienskies.mod.common.network.MessagePlayerStoppedPiloting;
import org.valkyrienskies.mod.common.network.MessageShipParticles;
import org.valkyrienskies.mod.common.network.MessageStartPiloting;
import org.valkyrienskies.mod.common.network.MessageStopPiloting;
import org.valkyrienskies.mod.common.network.ShipIndexDataMessage;
import org.valkyrienskies.mod.common.network.ShipTransformUpdateMessage;
import org.valkyrienskies.mod.common.piloting.PilotControlsMessage;
import org.valkyrienskies.mod.common.tileentity.TileEntityBoatChair;
import org.valkyrienskies.mod.common.tileentity.TileEntityCaptainsChair;
import org.valkyrienskies.mod.common.tileentity.TileEntityPassengerChair;
import org.valkyrienskies.mod.common.tileentity.TileEntityWaterPump;
import org.valkyrienskies.mod.fixes.darkness_lib_fix.VSDarknessLibAPILightProvider;
import org.valkyrienskies.mod.proxy.CommonProxy;
import rustic.common.blocks.BlockChair;
import valkyrienwarfare.api.RiftedValkyriumAPI;
import vazkii.quark.vanity.feature.SitInStairs;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ForkJoinPool;
import java.util.function.Function;

@Mod(
    modid = ValkyrienSkiesMod.MOD_ID,
    useMetadata = true
)
public class ValkyrienSkiesMod {
    public static final Logger LOGGER = LogManager.getLogger();
    // Used for registering stuff
    public static final List<Block> BLOCKS = new ArrayList<>();
    public static final List<Item> ITEMS = new ArrayList<>();

    // MOD INFO CONSTANTS
    public static final String MOD_ID = "valkyrienskies";

    // MOD INSTANCE
    @Instance(MOD_ID)
    public static ValkyrienSkiesMod INSTANCE;

    @SidedProxy(
        clientSide = "org.valkyrienskies.mod.proxy.ClientProxy",
        serverSide = "org.valkyrienskies.mod.proxy.ServerProxy"
    )
    public static CommonProxy proxy;

    static final int VS_ENTITY_LOAD_DISTANCE = 128;

    /**
     * This service is directly responsible for running collision tasks.
     */
    private static ForkJoinPool physicsThreadPool = null;

    @LegacyContent
    public Block captainsChair;
    @LegacyContent
    public Block passengerChair;
    @LegacyContent
    public Block waterPump;
    @LegacyContent
    public Block boatChair;
    @LegacyContent
    public Item shipTracker;
    public static SimpleNetworkWrapper physWrapperNetwork;
    public static SimpleNetworkWrapper physWrapperTransformUpdateNetwork;
    public static SimpleNetworkWrapper controlNetwork;
    public static CreativeTabs VS_CREATIVE_TAB;
    public static CreativeTabs RV_DEBUG_TAG;
    public Item SHIP_ASSEMBLER_STICK;
    public Item PHYSICS_STICK;
    public Item ENTITY_SHIP_LINKER_STICK;
    public Item SHIP_SIZE_LOCK_STICK;

    private static final List<String> MODULES = ImmutableList.of("vs_control", "vs_world");

    @EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        LOGGER.debug("Initializing configuration.");
        runConfiguration();

        //debug sticks
        RV_DEBUG_TAG = new TabRiftedValkyriumDebug();
        SHIP_ASSEMBLER_STICK = new ItemShipAssemblerStick();
        PHYSICS_STICK = new ItemPhysicsStick();
        ENTITY_SHIP_LINKER_STICK = new ItemEntityShipLinkerStick();
        SHIP_SIZE_LOCK_STICK = new ItemShipSizeLockStick();

        //legacy blocks and items
        registerItems();
        registerBlocks();

        LOGGER.debug("Instantiating the physics thread executor.");
        ValkyrienSkiesMod.physicsThreadPool = new ForkJoinPool(VSConfig.threadCount);

        LOGGER.debug("Initializing networks.");
        registerNetworks(event);

		VSCapabilityRegistry.registerCapabilities();

        //events for mod compat
        if (Loader.isModLoaded("locks")) MinecraftForge.EVENT_BUS.register(LocksCompat.class);
        if (Loader.isModLoaded("malisiscore")) MinecraftForge.EVENT_BUS.register(MalisisCoreCompat.class);
        if (Loader.isModLoaded("fluidlogged_api")) MinecraftForge.EVENT_BUS.register(FluidloggedAPICompat.class);
        if (Loader.isModLoaded("fairylights")) MinecraftForge.EVENT_BUS.register(FairyLightsCompat.class);
        if (Loader.isModLoaded("securitycraft")) MinecraftForge.EVENT_BUS.register(SecurityCraftCompat.class);

        proxy.preInit(event);

        LOGGER.debug("Initializing the Rifted Valkyrium API.");
        RiftedValkyriumAPI.registerProvider(new RiftedValkyriumAPIProvider());

        //default entity align w ship registry, includes mod compat stuff
        RiftedValkyriumAPI.setEntityAlignWithShip(EntityArmorStand.class, true);
        RiftedValkyriumAPI.setEntityAlignWithShip(EntityLeashKnot.class);
        if (Loader.isModLoaded("cfm")) RiftedValkyriumAPI.setEntityAlignWithShip(EntitySeat.class);
        if (Loader.isModLoaded("rustic")) RiftedValkyriumAPI.setEntityAlignWithShip(BlockChair.EntityChair.class);
        if (Loader.isModLoaded("sit")) RiftedValkyriumAPI.setEntityAlignWithShip(EntitySit.class);
        if (Loader.isModLoaded("quark")) RiftedValkyriumAPI.setEntityAlignWithShip(SitInStairs.Seat.class);
        if (Loader.isModLoaded("bibliocraft")) RiftedValkyriumAPI.setEntityAlignWithShip(jds.bibliocraft.entity.EntitySeat.class);
        if (Loader.isModLoaded("securitycraft")) RiftedValkyriumAPI.setEntityAlignWithShip(SecurityCamera.class);

        //default unloadable entities registry
        RiftedValkyriumAPI.setEntityUnloadWithShip(EntityArmorStand.class);
        RiftedValkyriumAPI.setEntityUnloadWithShip(EntityMinecart.class);
        RiftedValkyriumAPI.setEntityUnloadWithShip(EntityMinecartChest.class);
        RiftedValkyriumAPI.setEntityUnloadWithShip(EntityMinecartHopper.class);
        RiftedValkyriumAPI.setEntityUnloadWithShip(EntityMinecartFurnace.class);
        RiftedValkyriumAPI.setEntityUnloadWithShip(EntityMinecartCommandBlock.class);
        RiftedValkyriumAPI.setEntityUnloadWithShip(EntityBoat.class);

		registerDarknessLib();
    }

    //better do something about this shite
    private void registerDarknessLib() {
        // Register light provider with DarknessLib
        try {
            // Why yes, I am using some hacky reflection. I know theres an IMCEvent way to do it, but I can't get it to
            // work no matter what I do! So reflection it is!
            final Class clazz = Class.forName("com.shinoow.darknesslib.api.DarknessLibAPI");
            final Field instanceField = clazz.getDeclaredField("INSTANCE");
            final Field lightProvidersField = clazz.getDeclaredField("LIGHT_PROVIDERS");
            // Remove private from the fields
            instanceField.setAccessible(true);
            lightProvidersField.setAccessible(true);
            // Finally add the light provider
            final Object instance = instanceField.get(null);
            final List<Function<EntityPlayer, Integer>> lightProviders = (List<Function<EntityPlayer, Integer>>) lightProvidersField.get(instance);
            lightProviders.add(new VSDarknessLibAPILightProvider());
        }
        catch (Exception e) {}
    }

    @EventHandler
    public void init(FMLInitializationEvent event) {
        LOGGER.info("Valkyrien Skies Initialization: We are running on {} threads; 4 or more "
            + "is recommended!", Runtime.getRuntime().availableProcessors());
        proxy.init(event);

        isSpongePresent = Loader.isModLoaded("spongeforge");
    }

    @EventHandler
    public void postInit(FMLPostInitializationEvent event) {
        proxy.postInit(event);
    }

    @EventHandler
    public void loadComplete(FMLLoadCompleteEvent event) {
        VSConfig.sync();
    }

    @EventHandler
    public void serverStart(FMLServerStartingEvent event) {
        MinecraftServer server = event.getServer();
        ServerCommandManager manager = (ServerCommandManager) server.getCommandManager();
        manager.registerCommand(new MainCommand());
        manager.registerCommand(new VSConfigCommand("vsconfig", VSConfig.class, "vsc"));
    }

    private void registerNetworks(FMLStateEvent event) {
        physWrapperNetwork = NetworkRegistry.INSTANCE.newSimpleChannel("valkyrien_skies");
        physWrapperNetwork.registerMessage(
                ShipIndexDataMessage.Handler.class,
                ShipIndexDataMessage.class,
                0, Side.CLIENT
        );
        physWrapperNetwork.registerMessage(
                MessageEntityShipMovement.Handler.class,
                MessageEntityShipMovement.class,
                1, Side.CLIENT
        );
        physWrapperNetwork.registerMessage(
                MessageOarShip.Handler.class,
                MessageOarShip.class,
                2, Side.SERVER
        );
        physWrapperNetwork.registerMessage(
                MessageShipParticles.Handler.class,
                MessageShipParticles.class,
                3, Side.CLIENT
        );
        //malisis doors exclusive compat
        physWrapperNetwork.registerMessage(
                MessageMalisisChunkBlockRegistrations.Handler.class,
                MessageMalisisChunkBlockRegistrations.class,
                4, Side.CLIENT
        );
        physWrapperNetwork.registerMessage(
                MessageShipBedRespawn.Handler.class,
                MessageShipBedRespawn.class,
                5, Side.CLIENT
        );

        controlNetwork = NetworkRegistry.INSTANCE.newSimpleChannel("valkyrien_piloting");
        controlNetwork.registerMessage(
                PilotControlsMessage.Handler.class,
                PilotControlsMessage.class,
                0, Side.SERVER
        );
        controlNetwork.registerMessage(
                MessageStartPiloting.Handler.class,
                MessageStartPiloting.class,
                1, Side.CLIENT
        );
        controlNetwork.registerMessage(
                MessageStopPiloting.Handler.class,
                MessageStopPiloting.class,
                2, Side.CLIENT
        );
        controlNetwork.registerMessage(
                MessagePlayerStoppedPiloting.Handler.class,
                MessagePlayerStoppedPiloting.class,
                3, Side.SERVER
        );

        physWrapperTransformUpdateNetwork = NetworkRegistry.INSTANCE.newSimpleChannel("vs_ship_transforms");
        physWrapperTransformUpdateNetwork.registerMessage(
                ShipTransformUpdateMessage.Handler.class,
                ShipTransformUpdateMessage.class,
                0, Side.CLIENT
        );
    }

    @LegacyContent
    void registerRecipes(RegistryEvent.Register<IRecipe> event) {
        if (!VSConfig.chairRecipes) return;

        registerRecipe(event, "recipe_captains_chair", new ItemStack(captainsChair),
                    "SLS",
                    "VWV",
                    " S ",
                    'S', "stickWood",
                    'L', Items.LEATHER,
                    'W', "logWood",
                    'V', Items.DIAMOND
        );

        registerRecipe(event, "recipe_passenger_chair", new ItemStack(passengerChair),
                    "SLS",
                    "PWP",
                    " S ",
                    'S', "stickWood",
                    'L', Items.LEATHER,
                    'W', "logWood",
                    'P', "plankWood"
        );

        registerRecipe(event, "recipe_boat_chair", new ItemStack(boatChair),
                "SLS",
                "PWP",
                " S ",
                'S', "stickWood",
                'L', Items.LEATHER,
                'W', "logWood",
                'P', Items.PRISMARINE_SHARD
        );
    }

    @LegacyContent
    private static void registerRecipe(RegistryEvent.Register<IRecipe> event,
        String registryName, ItemStack out, Object... in) {
        CraftingHelper.ShapedPrimer primer = CraftingHelper.parseShaped(in);
        event.getRegistry()
            .register(new ShapedRecipes(
                ValkyrienSkiesMod.MOD_ID, primer.width, primer.height, primer.input, out)
                .setRegistryName(ValkyrienSkiesMod.MOD_ID, registryName));
    }

    /**
     * Initializes the configuration - {@link VSConfig}
     */
    private void runConfiguration() {
        VSConfig.sync();
    }

    @LegacyContent
    private void registerTileEntities() {
        GameRegistry.registerTileEntity(TileEntityCaptainsChair.class,
                new ResourceLocation(MOD_ID, "tile_captains_chair"));
        GameRegistry.registerTileEntity(TileEntityPassengerChair.class,
                new ResourceLocation(MOD_ID, "tile_passenger_chair"));
        GameRegistry.registerTileEntity(TileEntityWaterPump.class,
                new ResourceLocation(MOD_ID, "tile_water_pump"));
        GameRegistry.registerTileEntity(TileEntityBoatChair.class,
                new ResourceLocation(MOD_ID, "tile_boat_chair"));
    }

    @LegacyContent
    private void registerBlocks() {
        this.captainsChair = registerBlock(new BlockCaptainsChair());
        this.passengerChair = registerBlock(new BlockPassengerChair());
        this.waterPump = registerBlock(new BlockWaterPump());
        this.boatChair = registerBlock(new BlockBoatChair());


        this.registerTileEntities();
    }

    @LegacyContent
    private Block registerBlock(Block block) {
        ValkyrienSkiesMod.BLOCKS.add(block);
        ValkyrienSkiesMod.ITEMS.add(new ItemBlock(block).setRegistryName(block.getRegistryName()));
        return block;
    }

    @LegacyContent
    private void registerItems() {
        VS_CREATIVE_TAB = new TabValkyrienSkies(MOD_ID);
        this.shipTracker = new ItemShipTracker("vs_ship_tracker", true);
    }

    private static boolean isSpongePresent = false;

    public static ForkJoinPool getPhysicsThreadPool() {
        return physicsThreadPool;
    }

    public static boolean isSpongePresent() {
        return isSpongePresent;
    }
}
