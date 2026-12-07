package org.valkyrienskies.mod.common.config;

import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.config.Config;
import net.minecraftforge.common.config.Config.*;
import net.minecraftforge.common.config.ConfigManager;
import net.minecraftforge.fml.client.event.ConfigChangedEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;
import org.valkyrienskies.mod.common.annotation.LegacyContent;
import org.valkyrienskies.mod.common.command.config.ShortName;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

// NOTE: When updating names/comments remember to update them in the lang files.
@SuppressWarnings("WeakerAccess") // NOTE: Any forge config option MUST be "public"
@Config(modid = ValkyrienSkiesMod.MOD_ID)
public class VSConfig extends VSConfigTemplate {
    @Name("Ship Y Position Minimum")
    public static double shipLowerLimit = -30;

    @Name("Ship Y Position Maximum")
    public static double shipUpperLimit = 1000;

    @Name("Atmospheric Pressure Ceiling")
    @Comment({
            "Upward forces from physics blocks weaken as they approach this world height.",
            "They have full strength at Y=0 and no upward strength at or above this height. Default is 256."
    })
    @RangeDouble(min = 1D)
    public static double atmosphericPressureCeiling = 256D;

    @Name("Enable Gravity")
    public static boolean doGravity = true;

    @Name("Enable Physics Blocks")
    public static boolean doPhysicsBlocks = true;

    @Name("Render Ship Chunk Debug Outline")
    @Comment("When true all ship chunks will be rendered with a green outline (in debug rendering mode (f3 + b)).")
    public static boolean renderShipChunkClaimsInDebug = false;

    @Name("Debug Console Output")
    @Comment({
            "Not recommended unless you've encountered a strange bug, or the developers told you to enable this.",
            "Default is false."
    })
    public static boolean showAnnoyingDebugOutput = false;

    @Name("Physics Speed Multiplier")
    @Comment({
            "Default is 1 for 100% speed. Lower values cause slow motion physics, higher values cause high speed physics."
    })
    public static double physSpeedMultiplier = 1;

    @Name("Target TPS")
    @Comment({
        "Target TPS to run the physics world at"
    })
    public static double targetTps = 60;

    @Name("Oaring Items")
    @Comment("Items that players can use as oars. Entries use namespace:item or namespace:item:metadata.")
    public static String[] oaringItems = {
            "minecraft:wooden_shovel",
            "minecraft:stone_shovel",
            "minecraft:iron_shovel",
            "minecraft:golden_shovel",
            "minecraft:diamond_shovel"
    };

    @Name("Oaring Impulse")
    @Comment("The impulse in Newtons applied to a ship each time a player rows with an oaring item.")
    @RangeDouble(min = 0D)
    public static double oaringImpulse = 5000D;

    @Name("Oaring Cooldown Ticks")
    @Comment("The minimum delay in game ticks between rowing strokes.")
    @RangeInt(min = 0)
    public static int oaringCooldownTicks = 10;

    @Name("Invert Oaring Direction")
    @Comment("Invert direction a player goes in when rowing.")
    public static boolean invertOaringDirection = false;

    // @Name("Use dynamic steps")
    // @Comment("Step physics by time since last tick instead of a fixed number")
    // public static boolean useDynamicSteps = false;

    public static double getTimeSimulatedPerTick() {
        return physSpeedMultiplier / targetTps;
    }

    @Name("Number of Physics Threads")
    @Comment({
        "The number of threads to use for physics",
        "recommended to use your cpu's thread count minus 2.",
        "Cannot be set at runtime."
    })
    @RequiresMcRestart
    @RangeInt(min = 2)
    public static int threadCount = Math.max(2, Runtime.getRuntime().availableProcessors() - 2);

    @Name("Max Detected Ship Size")
    @Comment({
            "The largest size ship a physics infuser will attempt to make.",
            "If a ship is larger than this the infuser will assume it was placed on the ground and give up.",
            "Default is 15000 blocks."
    })
    public static int maxDetectedShipSize = 15000;

    @Name("Gravity Vector X")
    public static double gravityVecX = 0;

    @Name("Gravity Vector Y")
    public static double gravityVecY = -9.8;

    @Name("Gravity Vector Z")
    public static double gravityVecZ = 0;

    @Name("Ship max speed")
    @Comment("The maximum speed a ship can move in blocks per second. If a ship tries going faster than this its linear velocity will be clamped.")
    public static double shipMaxSpeed = 100.0;

    @Name("Ship angular speed")
    @Comment("The maximum speed a ship can rotate in radians per second. If a ship tries rotating faster than this its angular velocity will be clamped.")
    public static double shipMaxAngularSpeed = 100.0;

    @Name("Number of Ticks Players Stick to Ships")
    @Comment({
            "If a player touches a ship, then unless they touch another ship (or the ground) they will move along with the ship for this many ticks.",
            "After this number of ticks passes, the player will no longer move with the ship."
    })
    @RangeInt(min = 1)
    public static int ticksToStickToShip = 20;

    @LegacyContent
    @Name("Chair Recipes")
    @Comment({
        "Enable recipes for captain's chair/passenger's chair"
    })
    public static boolean chairRecipes = true;

    @Name("Fake Dimensions")
    @Comment({
        "A compatibility option: dimensions that are incapable of generating the VSWorldDataCapability are to be added to this list",
        "WARNING: only ever add \"FAKE\" dimensions you cannot enter that are used for inside things within some mods.",
        "Any \"normal\" dimension should fire the relevant events and create the VSWorldCapability upon generation.",
        "It is recommended that you remove the dimensions from the config if you aren't using the relevant mods:",
        "TrackedDummyWorld - GregTech"
    })
    public static String[] fakeDimensionBlacklist = {
            "TrackedDummyWorld"
    };

    @Name("Use Vanilla Explosions")
    @Comment({
        "If CUSTOM, vanilla explosions are replaced with a custom implementation which supports ships blocking",
        "explosion damage and is also faster. May have slightly different semantics for things like TNT cannons"
    })
    public static ExplosionMode explosionMode = ExplosionMode.CUSTOM;

    public enum ExplosionMode {
        VANILLA, SLOW_VANILLA, CUSTOM
    }

    @Name("Ship Loading Settings")
    @ShortName("shipLoadingSettings")
    @Comment({
            "Sets the distance at which ships get loaded/unloaded and watched/unwatched by nearby players.",
            "These settings must obey the following constraint:",
            "Player Watch Distance < Ship Load Distance < Ship Load Background Distance <= Player Unwatch Distance < Ship Unload Distance"
    })
    @LangKey("valkyrienskies.general.ship_loading_settings")
    public static final VSConfig.ShipLoadingSettings SHIP_LOADING_SETTINGS = new VSConfig.ShipLoadingSettings();

    @Name("Accurate Rain")
    @Comment("Prevents rain from going inside ships. Warning: mildly laggy")
    public static boolean accurateRain = true;

    @Name("No Fall Damage")
    @Comment("Prevents entities to take fall damage when on ship")
    public static boolean noFallDamageOnShip = true;

    @Name("Collision Transparent Entities")
    @Comment("Entities which should move through ships without stopping")
    public static String[] collisionTransparentEntities = {"tfc:falling_block"};

    @Ignore
    public static Set<ResourceLocation> collisionTransparentEntitiesSet;

    @Ignore
    public static Map<String, String> blockBreakDetailsMap;

    @Name("Multithreading Settings")
    @ShortName("multithreadingSettings")
    @Comment("For advanced users only")
    public static final MultithreadingSettings MULTITHREADING_SETTINGS = new MultithreadingSettings();

    public static class MultithreadingSettings {

        public boolean multithreadCollisionCacheUpdate = true;

    }

    public static class ShipLoadingSettings {
        @Name("Player Watch Ship Distance")
        @Comment("If a player's XZ distance to a ship is less than this, then if aren't already watching it, they will start watching that ship.")
        public double watchDistance = 128;

        @Name("Ship Load Distance")
        @Comment("If a player's XZ distance to a ship is less than this, then if that ship isn't already loaded in the world, it will be loaded in the world immediately.")
        public double loadDistance = 144;

        @Name("Ship Load Background Distance")
        @Comment("If a player's XZ distance to a ship is less than this, then if that ship isn't already loaded in the world, it will preload itself using background threads.")
        public double loadBackgroundDistance = 160;

        @Name("Player Unwatch Ship Distance")
        @Comment("If a player's XZ distance to a ship is greater than this, then if they're current watching it, they will stop watching that ship.")
        public double unwatchDistance = 160;

        @Name("Ship Unload Distance")
        @Comment("If there are no players within this XZ distance of a ship, then if that ship is currently loaded, it will unload itself.")
        public double unloadDistance = 192;

        @Name("Permanently loaded")
        @Comment("If ships should be permanently. Warning: may have unforseen consequences")
        public boolean permanentlyLoaded = false;

    }

    @LegacyContent
    @Name("(LEGACY) Ship Spawn Detector Blacklist")
    @Comment({
            "Blocks to not be included when assembling a ship using the legacy Physics Infuser.",
            "Entries use namespace:block for every state or namespace:block:metadata for one metadata value.",
            "NOTE THAT ADDONS MAY HAVE THEIR OWN SHIP ASSEMBLY BLACKLISTS/WHITELISTS."
    })
    public static String[] shipSpawnDetectorBlacklist = {
        "minecraft:air", "minecraft:dirt", "minecraft:grass", "minecraft:stone",
        "minecraft:tallgrass", "minecraft:water", "minecraft:flowing_water", "minecraft:sand",
        "minecraft:sandstone", "minecraft:gravel", "minecraft:ice", "minecraft:snow",
        "minecraft:snow_layer", "minecraft:lava", "minecraft:flowing_lava", "minecraft:grass_path",
        "minecraft:bedrock", "minecraft:end_portal_frame", "minecraft:end_portal",
        "minecraft:end_gateway", "minecraft:portal", "minecraft:clay", "minecraft:netherrack",
        "minecraft:magma", "minecraft:end_stone"
    };

    @Name("Blocks breakable by Ships on contact")
    @Comment({
            "Blocks that will be broken when they are touched by a ship.",
            "Entries use namespace:block for every state or namespace:block:metadata for one metadata value.",
            "Use -> to specify a replacement block (defaults to air)."
    })
    public static String[] blocksBreakableByShips = {
            "oe:kelp", "oe:seagrass:-1", "subaquatic:kelp", "subaquatic:seagrass:-1", "biomesoplenty:seaweed", "minecraft:waterlily",
            "minecraft:ice->minecraft:flowing_water"
    };

    @Name("Block Mass")
    @Comment({
            "Override the auto generated mass value of blocks.",
            "Entries use namespace:block=MASS for every state or namespace:block:metadata=MASS for one state.",
            "Mass values must be one of: NEGLIGIBLE, VERY_LIGHT, LIGHT, HEAVY, and VERY_HEAVY."
    })
    public static String[] blockMass = {"minecraft:grass=VERY_LIGHT", "minecraft:obsidian=VERY_HEAVY"};

    @Name("Show Ships in Minimap Mods")
    @LangKey("valkyrienskies.general.showshipinminimapmods")
    @Comment({
            "Show loaded ships on supported map mods.",
            "Supports Xaero's Minimap, Xaero's World Map, and JourneyMap."
    })
    public static boolean showShipInMinimapMods = false;

    @Name("Show Linear and Angular velocities in debug view")
    @Comment("Show linear and angular velocities acting on a ship when F3+H is enabled.")
    public static boolean showVelocitiesInDebug = false;

    @Name("Show Block Masses in debug view")
    @Comment("Show masses of blocks on a ship when F3+H is enabled.")
    public static boolean showBlockMassesInDebug = false;

    /**
     * Synchronizes the data in this class and the data in the forge configuration
     */
    public static void sync() {
        ConfigManager.sync(ValkyrienSkiesMod.MOD_ID, Type.INSTANCE);
        VSConfig.onSync();
        updateCached();
    }

    private static void updateCached() {
        collisionTransparentEntitiesSet = Arrays.stream(collisionTransparentEntities).map(ResourceLocation::new).collect(Collectors.toSet());
        blockBreakDetailsMap = Arrays.stream(blocksBreakableByShips).map(String::trim)
                .filter(entry -> !entry.isEmpty())
                .map(entry -> entry.split("->", 2))
                .collect(Collectors.toMap(
                        parts -> parts[0].trim(),
                        parts -> parts.length == 2 ? parts[1].trim() : "minecraft:air",
                        (first, second) -> first,
                        LinkedHashMap::new
                ));
    }

    static {
        updateCached();
    }

    @Mod.EventBusSubscriber(modid = ValkyrienSkiesMod.MOD_ID)
    @SuppressWarnings("unused")
    private static class EventHandler {

        @SubscribeEvent
        public static void onConfigChanged(final ConfigChangedEvent.OnConfigChangedEvent event) {
            if (event.getModID().equals(ValkyrienSkiesMod.MOD_ID)) {
                sync();
            }
        }
    }
}
