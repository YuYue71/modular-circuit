package tw.yuyue.origo.editor;

import java.util.*;
import net.minecraft.block.Block;
import net.minecraft.block.BlockEntityProvider;
import net.minecraft.block.entity.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.*;
import net.minecraft.entity.boss.WitherEntity;
import net.minecraft.entity.boss.dragon.EnderDragonEntity;
import net.minecraft.entity.decoration.*;
import net.minecraft.entity.decoration.painting.PaintingEntity;
import net.minecraft.entity.mob.*;
import net.minecraft.entity.passive.*;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.*;
import net.minecraft.entity.projectile.thrown.ThrownItemEntity;
import net.minecraft.entity.raid.RaiderEntity;
import net.minecraft.entity.vehicle.*;
import net.minecraft.item.*;
import net.minecraft.nbt.*;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.text.Text;
import net.minecraft.util.DyeColor;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import org.jetbrains.annotations.Nullable;

/**
 * What the data editors know a tag can hold (user decision: every key that can be changed is shown and can be
 * changed, also one the tag lacks now): for an entity by its class, for a block entity by its class, for an item
 * stack by its item, and inside a stack the entity it places (EntityTag: spawn eggs, armor stands, item frames,
 * paintings, boats) and the block entity it places (BlockEntityTag: a chest's contents, a sign's text). Each key has
 * a kind, which picks the panel's control (a switch for a flag, a styled field for a text component, an item row with
 * "from hand" for a stack, a search for registry ids, a list of mobs for passengers) and what a new value starts as.
 * Read from vanilla 1.20.4's own writeNbt/readNbt and writeCustomDataToNbt/readCustomDataFromNbt (also helpers such
 * as Angerable and SaddledComponent); keys vanilla writes only when set (Silent, NoGravity, Glowing, NoAI, a custom
 * name, effects) are the reason this table exists, since a missing key could not be added before.
 * A new game version (user question: what happens on an update): this table and BlockDataPlan's command format are
 * the version-bound parts; the panels and sessions only follow the kinds. A key the table misses still shows with
 * the value's own type and a hint of how to write it, so a stale table loses switches and missing keys, never data.
 * Ranks order the rows: 0 first (what players change most), 1 the kind's own keys, 2 last (position, timers,
 * bookkeeping). Within a rank, base classes come first. Keys a tag has that the table does not know still show,
 * after the known ones, with a control guessed from the value.
 *
 * Table syntax, one string per class or item kind: fields separated by spaces, each "name:type" with an optional
 * "=default" and a leading "^" (rank 0), "~" (rank 2) or "*" (a compound whose keys show at its own level, the
 * item's "tag"). Types: bool, byte, short, int, long, float, double, str, text (a JSON text component), uuid,
 * ints, item (a stack: {id, Count, tag}), any (shown as found, never added), id@registry (a string id), riders (an
 * entity's passengers, added from a list of mobs and edited by aiming at them), {fields} (a compound), [type] (a
 * list, "#hand" or "#armor" for the fixed equipment slots, "*3" for a fixed size, "%27" for stacks that name their
 * slot, slots 0 to 26, or "%2-17" for slots 2 to 16), and $name for a shape defined once (effects, enchantments).
 * Risk: the table follows 1.20.4; a later version renames keys (1.20.5 moved item data to components) and needs it
 * redone. A key wrongly listed only shows as an absent row; nothing is sent until the player edits it.
 * Depends on: vanilla entity, block entity and item classes, Registries, the client world (a throwaway entity tells
 * a spawn egg's entity class). Used by: EntityDataSession, ItemDataSession, BlockDataSession, DataList.
 */
final class DataSchema {
    enum Kind { BOOL, BYTE, SHORT, INT, LONG, FLOAT, DOUBLE, STRING, TEXT, UUID, INTS, ITEM, ANY, ID, COMPOUND, LIST, RIDERS }

    /**
     * A value's type: for an id its registry, for a compound its fields, for a list its element and slots. slotLo and
     * slotHi: the slots a list's stacks name (Slot, from slotLo up to before slotHi); 0 and 0 for stacks without.
     */
    record Type(Kind kind, @Nullable Shape shape, @Nullable Type element, @Nullable String registry, @Nullable String labels, int size,
                int slotLo, int slotHi) {
        static Type of(Kind kind) { return new Type(kind, null, null, null, null, 0, 0, 0); }
        static Type id(String registry) { return new Type(Kind.ID, null, null, registry, null, 0, 0, 0); }
        static Type compound(Shape shape) { return new Type(Kind.COMPOUND, shape, null, null, null, 0, 0, 0); }
        /** Fixed-size lists (equipment, positions) take no new elements and lose none. */
        boolean fixed() { return labels != null || size > 0; }
        /** Whether the list's stacks name their slot (a container's Items). */
        boolean slotted() { return slotHi > slotLo; }
    }

    /** One key: its type, its rank, whether its keys show at its own level, and its starting value as text. */
    record Field(String name, Type type, int rank, boolean flatten, @Nullable String fallback) {}

    /** The keys of a compound in the order shown. */
    record Shape(List<Field> fields) {
        static final Shape EMPTY = new Shape(List.of());

        @Nullable Field field(String name) {
            for (Field f : fields) if (f.name.equals(name)) return f;
            return null;
        }
    }

    private static final Map<String, Type> MACROS = new HashMap<>();
    static {
        macro("effect", "{id:id@mob_effect amplifier:byte duration:int=600 ambient:bool show_particles:bool=1 show_icon:bool=1}");
        macro("enchant", "{id:id@enchantment lvl:short=1}");
        macro("pos", "{X:int Y:int Z:int}");
        macro("block", "{Name:id@block Properties:any}");
        macro("explosion", "{Type:byte Flicker:bool Trail:bool Colors:ints FadeColors:ints}");
        macro("modifier", "{AttributeName:id@attribute Name:str Amount:double=1 Operation:int UUID:uuid Slot:str=mainhand}");
        macro("sign", "{messages:[text]*4 color:id@dye_color=black has_glowing_text:bool}");
    }

    private record Rule(Class<?> type, Shape shape) {}

    /** Entity rules, base classes before the classes that extend them. */
    private static final List<Rule> ENTITY = new ArrayList<>();
    static {
        entity(Entity.class, "^CustomName:text ^CustomNameVisible:bool ^Invulnerable:bool ^Silent:bool ^NoGravity:bool ^Glowing:bool"
                + " Fire:short=-1 HasVisualFire:bool TicksFrozen:int Air:short=300 ~Tags:[str] ~Pos:[double]*3 ~Motion:[double]*3"
                + " ~Rotation:[float]*2 ~FallDistance:float ~OnGround:bool ~PortalCooldown:int Passengers:riders ~UUID:uuid");
        entity(LivingEntity.class, "^Health:float=20 ^AbsorptionAmount:float"
                + " ^Attributes:[{Name:id@attribute Base:double Modifiers:[{Name:str Amount:double Operation:int UUID:uuid}]}]"
                + " ^active_effects:[$effect] ~HurtTime:short ~HurtByTimestamp:int ~DeathTime:short ~FallFlying:bool"
                + " ~SleepingX:int ~SleepingY:int ~SleepingZ:int ~Brain:any ~Team:str");
        entity(MobEntity.class, "^NoAI:bool ^PersistenceRequired:bool ^CanPickUpLoot:bool ^LeftHanded:bool ^HandItems:[item]#hand"
                + " ^ArmorItems:[item]#armor HandDropChances:[float]#hand ArmorDropChances:[float]#armor ~Leash:any"
                + " ~DeathLootTable:str ~DeathLootTableSeed:long");
        entity(ArmorStandEntity.class, "^Invisible:bool ^ShowArms:bool ^NoBasePlate:bool ^Small:bool ^Marker:bool ^HandItems:[item]#hand"
                + " ^ArmorItems:[item]#armor DisabledSlots:int Pose:{Head:[float]*3 Body:[float]*3 LeftArm:[float]*3"
                + " RightArm:[float]*3 LeftLeg:[float]*3 RightLeg:[float]*3}");
        entity(Angerable.class, "AngerTime:int AngryAt:uuid");
        entity(PassiveEntity.class, "^Age:int ForcedAge:int");
        entity(AnimalEntity.class, "InLove:int LoveCause:uuid");
        entity(TameableEntity.class, "^Owner:uuid ^Sitting:bool");
        entity(PigEntity.class, "^Saddle:bool");
        entity(StriderEntity.class, "^Saddle:bool");
        entity(AbstractHorseEntity.class, "^Tame:bool ^Owner:uuid ^SaddleItem:item Bred:bool EatingHaystack:bool Temper:int");
        entity(HorseEntity.class, "^Variant:int ^ArmorItem:item");
        entity(AbstractDonkeyEntity.class, "^ChestedHorse:bool Items:[item]%2-17");
        entity(LlamaEntity.class, "^Variant:int ^DecorItem:item Strength:int=3");
        entity(TraderLlamaEntity.class, "DespawnDelay:int");
        entity(CamelEntity.class, "~LastPoseTick:long");
        entity(SkeletonHorseEntity.class, "SkeletonTrap:bool SkeletonTrapTime:int");
        entity(AxolotlEntity.class, "^Variant:int FromBucket:bool");
        entity(FishEntity.class, "FromBucket:bool");
        entity(PufferfishEntity.class, "^PuffState:int");
        entity(TropicalFishEntity.class, "^Variant:int");
        entity(TadpoleEntity.class, "^Age:int");
        entity(BatEntity.class, "BatFlags:byte");
        entity(BeeEntity.class, "^HasNectar:bool ^HasStung:bool CannotEnterHiveTicks:int CropsGrownSincePollination:int"
                + " TicksSincePollination:int FlowerPos:$pos HivePos:$pos");
        entity(CatEntity.class, "^variant:id@cat_variant CollarColor:byte=14");
        entity(ChickenEntity.class, "EggLayTime:int IsChickenJockey:bool");
        entity(CreeperEntity.class, "^powered:bool ^ignited:bool Fuse:short=30 ExplosionRadius:byte=3");
        entity(DolphinEntity.class, "GotFish:bool Moistness:int=2400 TreasurePosX:int TreasurePosY:int TreasurePosZ:int");
        entity(EnderDragonEntity.class, "DragonPhase:int DragonDeathTime:int");
        entity(EndermanEntity.class, "^carriedBlockState:$block");
        entity(EndermiteEntity.class, "Lifetime:int");
        entity(FoxEntity.class, "^Type:str=red Sitting:bool Sleeping:bool Crouching:bool Trusted:[uuid]");
        entity(FrogEntity.class, "^variant:id@frog_variant");
        entity(GoatEntity.class, "^IsScreamingGoat:bool HasLeftHorn:bool=1 HasRightHorn:bool=1");
        entity(GlowSquidEntity.class, "DarkTicksRemaining:int");
        entity(HoglinEntity.class, "IsImmuneToZombification:bool CannotBeHunted:bool TimeInOverworld:int");
        entity(AbstractPiglinEntity.class, "IsImmuneToZombification:bool TimeInOverworld:int");
        entity(PiglinEntity.class, "^IsBaby:bool CannotHunt:bool Inventory:[item]");
        entity(IronGolemEntity.class, "PlayerCreated:bool");
        entity(SnowGolemEntity.class, "^Pumpkin:bool=1");
        entity(MooshroomEntity.class, "^Type:str=red stew_effects:[{id:id@mob_effect duration:int=160}]");
        entity(OcelotEntity.class, "Trusting:bool");
        entity(PandaEntity.class, "^MainGene:str=normal ^HiddenGene:str=normal");
        entity(ParrotEntity.class, "^Variant:int");
        entity(PhantomEntity.class, "^Size:int AX:int AY:int AZ:int");
        entity(RabbitEntity.class, "^RabbitType:int MoreCarrotTicks:int");
        entity(SheepEntity.class, "^Color:byte ^Sheared:bool");
        entity(ShulkerEntity.class, "^Color:byte=16 Peek:byte AttachFace:byte");
        entity(SkeletonEntity.class, "StrayConversionTime:int=-1");
        entity(SlimeEntity.class, "^Size:int wasOnGround:bool");
        entity(SpellcastingIllagerEntity.class, "SpellTicks:int");
        entity(PatrolEntity.class, "PatrolLeader:bool Patrolling:bool PatrolTarget:$pos");
        entity(RaiderEntity.class, "CanJoinRaid:bool RaidId:int Wave:int");
        entity(RavagerEntity.class, "AttackTick:int StunTick:int RoarTick:int");
        entity(TurtleEntity.class, "HasEgg:bool HomePosX:int HomePosY:int HomePosZ:int TravelPosX:int TravelPosY:int TravelPosZ:int");
        entity(VexEntity.class, "LifeTicks:int BoundX:int BoundY:int BoundZ:int");
        entity(VindicatorEntity.class, "Johnny:bool");
        entity(WitherEntity.class, "Invul:int");
        entity(WolfEntity.class, "CollarColor:byte=14");
        entity(ZoglinEntity.class, "^IsBaby:bool");
        entity(ZombieEntity.class, "^IsBaby:bool CanBreakDoors:bool InWaterTime:int=-1 DrownedConversionTime:int=-1");
        entity(MerchantEntity.class, "Offers:{Recipes:[{buy:item buyB:item sell:item uses:int maxUses:int=12 rewardExp:bool=1 xp:int=1"
                + " priceMultiplier:float specialPrice:int demand:int}]} Inventory:[item]");
        entity(VillagerEntity.class, "^VillagerData:{type:id@villager_type=minecraft:plains profession:id@villager_profession=minecraft:none level:int=1}"
                + " Xp:int FoodLevel:byte Gossips:any LastRestock:long LastGossipDecay:long RestocksToday:int"
                + " AssignProfessionWhenSpawned:bool");
        entity(ZombieVillagerEntity.class, "^VillagerData:{type:id@villager_type=minecraft:plains profession:id@villager_profession=minecraft:none level:int=1}"
                + " ConversionTime:int=-1 ConversionPlayer:uuid Offers:any Gossips:any Xp:int");
        entity(WanderingTraderEntity.class, "DespawnDelay:int WanderTarget:$pos");
        entity(AllayEntity.class, "CanDuplicate:bool=1 DuplicationCooldown:int Inventory:[item] ~listener:any");
        entity(WardenEntity.class, "~anger:any ~listener:any");
        entity(ExperienceOrbEntity.class, "^Value:short=1 Count:int=1 Age:short Health:short=5");
        entity(ItemEntity.class, "^Item:item PickupDelay:short Age:short Health:short=5 Owner:uuid Thrower:uuid");
        entity(AbstractDecorationEntity.class, "~TileX:int ~TileY:int ~TileZ:int");
        entity(ItemFrameEntity.class, "^Item:item ^Invisible:bool ^Fixed:bool ItemRotation:byte ItemDropChance:float=1 Facing:byte");
        entity(PaintingEntity.class, "^variant:id@painting_variant facing:byte");
        entity(FallingBlockEntity.class, "^BlockState:$block Time:int DropItem:bool=1 HurtEntities:bool FallHurtAmount:float"
                + " FallHurtMax:int=40 CancelDrop:bool TileEntityData:any");
        entity(TntEntity.class, "^fuse:short=80 block_state:$block");
        entity(AbstractMinecartEntity.class, "CustomDisplayTile:bool DisplayState:$block DisplayOffset:int");
        entity(StorageMinecartEntity.class, "Items:[item] LootTable:str LootTableSeed:long");
        entity(ChestMinecartEntity.class, "Items:[item]%27");
        entity(HopperMinecartEntity.class, "Items:[item]%5");
        entity(ChestBoatEntity.class, "Items:[item]%27 LootTable:str LootTableSeed:long");
        entity(BoatEntity.class, "^Type:str=oak");
        entity(TntMinecartEntity.class, "TNTFuse:int=-1");
        entity(FurnaceMinecartEntity.class, "Fuel:short PushX:double PushZ:double");
        entity(HopperMinecartEntity.class, "Enabled:bool=1");
        entity(ProjectileEntity.class, "Owner:uuid LeftOwner:bool HasBeenShot:bool");
        entity(PersistentProjectileEntity.class, "^damage:double=2 ^pickup:byte ^crit:bool PierceLevel:byte ShotFromCrossbow:bool"
                + " SoundEvent:str life:short shake:byte inGround:bool inBlockState:any item:item");
        entity(ArrowEntity.class, "Potion:id@potion Color:int=-1 custom_potion_effects:[$effect]");
        entity(SpectralArrowEntity.class, "Duration:int=200");
        entity(TridentEntity.class, "DealtDamage:bool");
        entity(ThrownItemEntity.class, "^Item:item");
        entity(ExplosiveProjectileEntity.class, "power:[double]*3");
        entity(AbstractFireballEntity.class, "^Item:item");
        entity(FireballEntity.class, "^ExplosionPower:byte=1");
        entity(WitherSkullEntity.class, "dangerous:bool");
        entity(FireworkRocketEntity.class, "^FireworksItem:item Life:int LifeTime:int ShotAtAngle:bool");
        entity(ShulkerBulletEntity.class, "Steps:int Target:uuid Dir:int TXD:double TYD:double TZD:double");
        entity(EyeOfEnderEntity.class, "Item:item");
        entity(EvokerFangsEntity.class, "Warmup:int Owner:uuid");
        entity(AreaEffectCloudEntity.class, "^Radius:float=3 ^Duration:int=600 ^Potion:id@potion effects:[$effect] Age:int WaitTime:int=20"
                + " ReapplicationDelay:int=20 DurationOnUse:int RadiusOnUse:float RadiusPerTick:float Color:int Particle:str Owner:uuid");
        entity(MarkerEntity.class, "data:any");
        entity(InteractionEntity.class, "^width:float=1 ^height:float=1 response:bool attack:any interaction:any");
        entity(DisplayEntity.class, "transformation:any billboard:str=fixed brightness:{sky:int block:int} view_range:float=1"
                + " shadow_radius:float shadow_strength:float=1 width:float height:float glow_color_override:int=-1"
                + " interpolation_duration:int teleport_duration:int start_interpolation:int");
        entity(DisplayEntity.ItemDisplayEntity.class, "^item:item item_display:str=none");
        entity(DisplayEntity.BlockDisplayEntity.class, "^block_state:$block");
        entity(DisplayEntity.TextDisplayEntity.class, "^text:text line_width:int=200 text_opacity:byte=-1 background:int=1073741824"
                + " shadow:bool see_through:bool default_background:bool alignment:str=center");
    }

    /**
     * A player's keys, instead of the entity rules (which would offer keys a player ignores, such as a custom name):
     * the ones that can be changed (analysis.PlayerDataPlan says how), what players change most first. The rest of a
     * player's tag shows after them, read only.
     */
    private static final Shape PLAYER = ranked(parse("^Health:float=20 ^AbsorptionAmount:float ^foodLevel:int=20 ^foodSaturationLevel:float=5"
            + " ^playerGameType:int ^XpLevel:int ^XpP:float ^active_effects:[$effect]"
            + " ^abilities:{flying:bool mayfly:bool instabuild:bool invulnerable:bool mayBuild:bool=1 flySpeed:float=0.05 walkSpeed:float=0.1}"
            + " ^Inventory:[item]%36 ^EnderItems:[item]%27 ^Attributes:[{Name:id@attribute Base:double Modifiers:[{Name:str Amount:double Operation:int UUID:uuid}]}]"
            + " Pos:[double]*3 Rotation:[float]*2 Motion:[double]*3 SelectedItemSlot:int Invulnerable:bool Glowing:bool Silent:bool NoGravity:bool"
            + " Air:short=300 Fire:short=-1 TicksFrozen:int foodExhaustionLevel:float SpawnX:int SpawnY:int SpawnZ:int SpawnAngle:float"
            + " SpawnDimension:str SpawnForced:bool Tags:[str] Score:int XpTotal:int FallDistance:float PortalCooldown:int Passengers:riders"
            + " ~Dimension:str ~UUID:uuid ~OnGround:bool ~seenCredits:bool ~FallFlying:bool").fields());

    /**
     * Block entity rules, base classes first, from 1.20.4's writeNbt of each (checked against the game's own key
     * strings). Containers name each stack's slot; a sign's lines are text components.
     */
    private static final List<Rule> BLOCK = new ArrayList<>();
    static {
        block(LockableContainerBlockEntity.class, "^CustomName:text Lock:str");
        block(LootableContainerBlockEntity.class, "~LootTable:str ~LootTableSeed:long");
        block(ChestBlockEntity.class, "^Items:[item]%27");
        block(BarrelBlockEntity.class, "^Items:[item]%27");
        block(ShulkerBoxBlockEntity.class, "^Items:[item]%27");
        block(DispenserBlockEntity.class, "^Items:[item]%9");
        block(HopperBlockEntity.class, "^Items:[item]%5 TransferCooldown:int");
        block(AbstractFurnaceBlockEntity.class, "^Items:[item]%3 BurnTime:short CookTime:short CookTimeTotal:short RecipesUsed:any");
        block(BrewingStandBlockEntity.class, "^Items:[item]%5 BrewTime:short Fuel:byte");
        block(ChiseledBookshelfBlockEntity.class, "^Items:[item]%6 last_interacted_slot:int=-1");
        block(CampfireBlockEntity.class, "^Items:[item]%4 CookingTimes:ints CookingTotalTimes:ints");
        block(LecternBlockEntity.class, "^Book:item Page:int");
        block(JukeboxBlockEntity.class, "^RecordItem:item IsPlaying:bool RecordStartTick:long TickCount:long");
        block(DecoratedPotBlockEntity.class, "^sherds:[id@item]*4 ^item:item ~LootTable:str ~LootTableSeed:long");
        block(BrushableBlockEntity.class, "^item:item hit_direction:int ~LootTable:str ~LootTableSeed:long");
        block(SignBlockEntity.class, "^front_text:$sign ^back_text:$sign ^is_waxed:bool");
        block(BannerBlockEntity.class, "^CustomName:text ^Patterns:[{Pattern:str Color:int}]");
        block(BeehiveBlockEntity.class, "^Bees:[{EntityData:any TicksInHive:int MinOccupationTicks:int=600}] FlowerPos:$pos");
        block(MobSpawnerBlockEntity.class, "^SpawnData:{entity:{id:id@entity_type}} Delay:short=20 MinSpawnDelay:short=200"
                + " MaxSpawnDelay:short=800 SpawnCount:short=4 MaxNearbyEntities:short=6 RequiredPlayerRange:short=16 SpawnRange:short=4"
                + " SpawnPotentials:any");
        block(CommandBlockBlockEntity.class, "^Command:str ^auto:bool TrackOutput:bool=1 SuccessCount:int powered:bool conditionMet:bool"
                + " CustomName:text LastOutput:text UpdateLastExecution:bool=1 LastExecution:long");
        block(BeaconBlockEntity.class, "^primary_effect:id@mob_effect ^secondary_effect:id@mob_effect Levels:int CustomName:text Lock:str");
        block(SkullBlockEntity.class, "SkullOwner:any note_block_sound:str");
        block(EnchantingTableBlockEntity.class, "^CustomName:text");
        block(EndGatewayBlockEntity.class, "Age:long ExitPortal:$pos ExactTeleport:bool");
        block(StructureBlockBlockEntity.class, "^mode:str=DATA ^name:str posX:int posY:int=1 posZ:int sizeX:int sizeY:int sizeZ:int"
                + " rotation:str=NONE mirror:str=NONE ignoreEntities:bool=1 powered:bool showair:bool showboundingbox:bool=1 integrity:float=1"
                + " seed:long author:str metadata:str");
        block(JigsawBlockEntity.class, "^name:str ^target:str ^pool:str ^final_state:str joint:str placement_priority:int selection_priority:int");
        block(ConduitBlockEntity.class, "Target:uuid");
        block(SculkSensorBlockEntity.class, "last_vibration_frequency:int ~listener:any");
        block(SculkShriekerBlockEntity.class, "warning_level:int ~listener:any");
        block(SculkCatalystBlockEntity.class, "~cursors:any");
        block(ComparatorBlockEntity.class, "OutputSignal:int");
        block(PistonBlockEntity.class, "^blockState:$block facing:int progress:float extending:bool source:bool");
    }

    /**
     * Item rules: the keys under "tag" for every item, then by the item's class. display.color only for dyeable
     * items (leather armor), the only ones it changes; a rule's display would replace the whole compound.
     */
    private static final String ITEM_REST = " ^Enchantments:[$enchant] HideFlags:int CustomModelData:int RepairCost:int"
            + " AttributeModifiers:[$modifier] CanDestroy:[str] CanPlaceOn:[str]";
    private static final String ITEM_BASE = "^display:{^Name:text ^Lore:[text]}" + ITEM_REST;
    private static final String ITEM_DYED = "^display:{^Name:text ^Lore:[text] ^color:int}" + ITEM_REST;
    private static final Shape DAMAGEABLE = parse("^Damage:int ^Unbreakable:bool");
    private static final List<Rule> ITEM = new ArrayList<>();
    static {
        item(EnchantedBookItem.class, "^StoredEnchantments:[$enchant]");
        item(PotionItem.class, "^Potion:id@potion CustomPotionEffects:[$effect] CustomPotionColor:int");
        item(TippedArrowItem.class, "^Potion:id@potion CustomPotionEffects:[$effect] CustomPotionColor:int");
        item(ArmorItem.class, "Trim:{material:str pattern:str}");
        item(CrossbowItem.class, "Charged:bool ChargedProjectiles:[item]");
        item(BundleItem.class, "Items:[item]");
        item(FireworkRocketItem.class, "^Fireworks:{Flight:byte=1 Explosions:[$explosion]}");
        item(FireworkStarItem.class, "^Explosion:$explosion");
        item(WrittenBookItem.class, "^title:str ^author:str generation:int resolved:bool pages:[text]");
        item(WritableBookItem.class, "^pages:[str]");
        item(PlayerHeadItem.class, "^SkullOwner:str");
        item(BlockItem.class, "BlockStateTag:any");
        item(CompassItem.class, "LodestoneTracked:bool LodestonePos:$pos LodestoneDimension:str");
        item(FilledMapItem.class, "map:int");
        item(SuspiciousStewItem.class, "effects:[{id:id@mob_effect duration:int=160}]");
        item(GoatHornItem.class, "instrument:str");
    }

    private static final Map<Class<?>, Shape> ENTITY_CACHE = new HashMap<>(), BLOCK_CACHE = new HashMap<>();
    /** By item id and the id of the entity it places ("minecraft:pig_spawn_egg|minecraft:pig"). */
    private static final Map<String, Shape> ITEM_CACHE = new HashMap<>();
    /** The class of each entity type and the block entity class of each block, found once from a throwaway one. */
    private static final Map<EntityType<?>, Class<?>> ENTITY_CLASS = new HashMap<>();
    private static final Map<Block, Optional<Class<?>>> BLOCK_CLASS = new HashMap<>();

    private DataSchema() {}

    // ---- lookup -----------------------------------------------------------------------------------------------

    /** Every key an entity of this class can hold, ordered by rank. */
    static Shape entity(Entity e) { return entity(e.getClass()); }

    static Shape entity(Class<?> c) {
        if (PlayerEntity.class.isAssignableFrom(c)) return PLAYER;
        return ENTITY_CACHE.computeIfAbsent(c, k -> {
            var out = new ArrayList<Field>();
            for (Rule r : ENTITY) if (r.type.isAssignableFrom(k)) merge(out, r.shape);
            return ranked(out);
        });
    }

    /** Every key a block entity of this class can hold, ordered by rank; EMPTY for a class the table does not know. */
    static Shape blockEntity(Class<?> c) {
        return BLOCK_CACHE.computeIfAbsent(c, k -> {
            var out = new ArrayList<Field>();
            for (Rule r : BLOCK) if (r.type.isAssignableFrom(k)) merge(out, r.shape);
            return ranked(out);
        });
    }

    /** The block entity class a block makes, from a throwaway one; null for a block without one. */
    static @Nullable Class<?> blockEntityClass(Block block) {
        return BLOCK_CLASS.computeIfAbsent(block, b -> {
            if (!(b instanceof BlockEntityProvider provider)) return Optional.empty();
            try {
                BlockEntity made = provider.createBlockEntity(BlockPos.ORIGIN, b.getDefaultState());
                return Optional.ofNullable(made == null ? null : made.getClass());
            } catch (RuntimeException e) {
                // A block whose block entity needs more than a position and a state (a mod's): its tag stays unknown.
                return Optional.empty();
            }
        }).orElse(null);
    }

    /**
     * An entity type's class, from a throwaway entity made in the client world and never added to it; Entity when
     * none can be made (no world yet, a type that needs more than a world, such as the player).
     */
    static Class<?> entityClass(EntityType<?> type) {
        var known = ENTITY_CLASS.get(type);
        if (known != null) return known;
        var client = MinecraftClient.getInstance();
        var world = client == null ? null : client.world;
        if (world == null) return Entity.class;
        Class<?> found = Entity.class;
        try {
            Entity made = type.create(world);
            if (made != null) found = made.getClass();
        } catch (RuntimeException e) {
            found = Entity.class;
        }
        ENTITY_CLASS.put(type, found);
        return found;
    }

    /** The entity an item places with its EntityTag; null for an item that places none or ignores it (minecarts). */
    static @Nullable EntityType<?> placed(Item item, @Nullable NbtCompound tag) {
        if (item instanceof SpawnEggItem egg) return egg.getEntityType(tag);
        if (item instanceof ArmorStandItem) return EntityType.ARMOR_STAND;
        if (item == Items.ITEM_FRAME) return EntityType.ITEM_FRAME;
        if (item == Items.GLOW_ITEM_FRAME) return EntityType.GLOW_ITEM_FRAME;
        if (item == Items.PAINTING) return EntityType.PAINTING;
        if (item instanceof BoatItem) return Registries.ITEM.getId(item).getPath().contains("chest_") ? EntityType.CHEST_BOAT : EntityType.BOAT;
        return null;
    }

    /**
     * A stack tag ({id, Count, tag}) as the item it names has it; the bare stack keys for an unknown item. An item that
     * places an entity or a block entity gets that one's keys under EntityTag or BlockEntityTag.
     */
    static Shape item(@Nullable NbtCompound stack) {
        var id = stack == null ? null : Identifier.tryParse(stack.getString("id"));
        Item item = id != null && Registries.ITEM.containsId(id) ? Registries.ITEM.get(id) : Items.AIR;
        var tagNbt = stack != null && stack.contains("tag", NbtElement.COMPOUND_TYPE) ? stack.getCompound("tag") : null;
        var places = placed(item, tagNbt);
        String key = Registries.ITEM.getId(item) + "|" + (places == null ? "" : Registries.ENTITY_TYPE.getId(places));
        return ITEM_CACHE.computeIfAbsent(key, k -> {
            var tag = new ArrayList<Field>();
            merge(tag, parse(item instanceof DyeableItem ? ITEM_DYED : ITEM_BASE));
            if (item.getMaxDamage() > 0) merge(tag, DAMAGEABLE);
            for (Rule r : ITEM) if (r.type.isInstance(item)) merge(tag, r.shape);
            if (places != null) tag.add(new Field("EntityTag", Type.compound(placedEntity(places, item instanceof SpawnEggItem)), 0, false, null));
            var be = item instanceof BlockItem block ? blockEntityClass(block.getBlock()) : null;
            if (be != null) tag.add(new Field("BlockEntityTag", Type.compound(blockEntity(be)), 0, false, null));
            var root = new ArrayList<Field>();
            root.add(new Field("id", Type.id("item"), 0, false, "minecraft:stone"));
            root.add(new Field("Count", Type.of(Kind.BYTE), 0, false, "1"));
            root.add(new Field("tag", Type.compound(ranked(tag)), 1, true, null));
            return new Shape(List.copyOf(root));
        });
    }

    /**
     * The keys an item's EntityTag can set: the entity's own, without what only a living entity in the world has
     * (rank 2: position, motion, UUID, timers) and its passengers; a spawn egg's also chooses the entity (id).
     */
    private static Shape placedEntity(EntityType<?> type, boolean egg) {
        var out = new ArrayList<Field>();
        if (egg) out.add(new Field("id", Type.id("entity_type"), 0, false, Registries.ENTITY_TYPE.getId(type).toString()));
        for (Field f : entity(entityClass(type)).fields)
            if (f.rank < 2 && f.type.kind != Kind.RIDERS) out.add(f);
        return new Shape(List.copyOf(out));
    }

    /** A later rule's key replaces an earlier one of the same name in place; new keys go at the end. */
    private static void merge(List<Field> into, Shape shape) {
        for (Field f : shape.fields) {
            int at = -1;
            for (int i = 0; i < into.size(); i++) if (into.get(i).name.equals(f.name)) at = i;
            if (at >= 0) into.set(at, f);
            else into.add(f);
        }
    }

    private static Shape ranked(List<Field> fields) {
        var out = new ArrayList<>(fields);
        out.sort(Comparator.comparingInt(Field::rank)); // stable: base classes stay first within a rank
        return new Shape(List.copyOf(out));
    }

    /** What a key of this type starts as when the player first edits it. */
    static NbtElement fresh(Type t, @Nullable String fallback) {
        String v = fallback == null ? "" : fallback;
        return switch (t.kind) {
            case BOOL, BYTE -> NbtByte.of((byte) number(v));
            case SHORT -> NbtShort.of((short) number(v));
            case INT -> NbtInt.of((int) number(v));
            case LONG -> NbtLong.of((long) number(v));
            case FLOAT -> NbtFloat.of((float) number(v));
            case DOUBLE -> NbtDouble.of(number(v));
            case STRING, ID -> NbtString.of(v);
            case TEXT -> NbtString.of("\"\"");
            case UUID -> NbtHelper.fromUuid(java.util.UUID.randomUUID());
            case INTS -> new NbtIntArray(new int[0]);
            case ITEM -> new NbtCompound();
            case COMPOUND, ANY -> {
                var c = new NbtCompound();
                if (t.shape != null && t.kind == Kind.COMPOUND)
                    for (Field f : t.shape.fields) if (f.fallback != null) c.put(f.name, fresh(f.type, f.fallback));
                yield c;
            }
            case LIST, RIDERS -> {
                var l = new NbtList();
                if (t.element != null) for (int i = 0; i < t.size; i++) l.add(fresh(t.element, null));
                yield l;
            }
        };
    }

    private static double number(String v) {
        try {
            return v.isEmpty() ? 0 : Double.parseDouble(v);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * A new list element whose id is chosen (an effect, an enchantment, a modifier): the element's own defaults with
     * every id key set to it, and a new UUID where one is needed.
     */
    static NbtCompound element(Type list, String id) {
        var c = new NbtCompound();
        var shape = list.element == null ? null : list.element.shape;
        if (shape == null) return c;
        for (Field f : shape.fields) {
            if (f.type.kind == Kind.ID) c.putString(f.name, id);
            else if (f.type.kind == Kind.UUID) c.putUuid(f.name, java.util.UUID.randomUUID());
            else if (f.fallback != null || f.type.kind.ordinal() <= Kind.DOUBLE.ordinal()) c.put(f.name, fresh(f.type, f.fallback));
        }
        // A modifier's name is its attribute until the player names it.
        if (shape.field("Name") != null && shape.field("AttributeName") != null) c.putString("Name", id);
        return c;
    }

    /** The registry an id list is chosen from: the id key of its element, or null when it has none. */
    static @Nullable String chosen(Type list) {
        var shape = list.element == null ? null : list.element.shape;
        if (shape == null) return null;
        for (Field f : shape.fields) if (f.type.kind == Kind.ID) return f.type.registry;
        return null;
    }

    // ---- registries -------------------------------------------------------------------------------------------

    private static @Nullable Registry<?> registry(String name) {
        return switch (name) {
            case "mob_effect" -> Registries.STATUS_EFFECT;
            case "enchantment" -> Registries.ENCHANTMENT;
            case "attribute" -> Registries.ATTRIBUTE;
            case "item" -> Registries.ITEM;
            case "block" -> Registries.BLOCK;
            case "potion" -> Registries.POTION;
            case "cat_variant" -> Registries.CAT_VARIANT;
            case "frog_variant" -> Registries.FROG_VARIANT;
            case "painting_variant" -> Registries.PAINTING_VARIANT;
            case "villager_type" -> Registries.VILLAGER_TYPE;
            case "villager_profession" -> Registries.VILLAGER_PROFESSION;
            case "entity_type", "mob" -> Registries.ENTITY_TYPE;
            default -> null;
        };
    }

    private static final Map<String, List<String>> IDS = new HashMap<>();

    /**
     * Every id of a registry, sorted, read once (the registries do not change while the game runs). Two lists are not
     * registries: "mob", the entity types with a spawn egg (user decision: passengers are chosen from the basic
     * mobs), and "dye_color", the 16 dye names a sign's text color takes.
     */
    static List<String> ids(String name) {
        return IDS.computeIfAbsent(name, n -> {
            var out = new ArrayList<String>();
            if (n.equals("dye_color")) {
                for (DyeColor c : DyeColor.values()) out.add(c.getName());
                return List.copyOf(out);
            }
            var r = registry(n);
            if (r == null) return List.of();
            for (Identifier id : r.getIds()) {
                if (n.equals("mob") && SpawnEggItem.forEntity(Registries.ENTITY_TYPE.get(id)) == null) continue;
                out.add(id.toString());
            }
            Collections.sort(out);
            return List.copyOf(out);
        });
    }

    /** The game's name of a registry entry ("Speed" for minecraft:speed); null when it has none. */
    static @Nullable Text name(String registry, String id) {
        var key = Identifier.tryParse(id);
        if (key == null) return null;
        return switch (registry) {
            case "mob_effect" -> Registries.STATUS_EFFECT.containsId(key) ? Registries.STATUS_EFFECT.get(key).getName() : null;
            case "enchantment" -> Registries.ENCHANTMENT.containsId(key) ? Text.translatable(Registries.ENCHANTMENT.get(key).getTranslationKey()) : null;
            case "attribute" -> Registries.ATTRIBUTE.containsId(key) ? Text.translatable(Registries.ATTRIBUTE.get(key).getTranslationKey()) : null;
            case "item" -> Registries.ITEM.containsId(key) ? Registries.ITEM.get(key).getName() : null;
            case "block" -> {
                Block b = Registries.BLOCK.containsId(key) ? Registries.BLOCK.get(key) : null;
                yield b == null ? null : b.getName();
            }
            case "potion" -> Registries.POTION.containsId(key)
                    ? Text.translatable(Registries.POTION.get(key).finishTranslationKey(Items.POTION.getTranslationKey() + ".effect.")) : null;
            case "villager_profession" -> Registries.VILLAGER_PROFESSION.containsId(key) ? Text.translatable("entity.minecraft.villager." + key.getPath()) : null;
            case "entity_type", "mob" -> Registries.ENTITY_TYPE.containsId(key) ? Registries.ENTITY_TYPE.get(key).getName() : null;
            case "dye_color" -> DyeColor.byName(id, null) == null ? null : Text.translatable("color.minecraft." + id);
            default -> null;
        };
    }

    // ---- table syntax -----------------------------------------------------------------------------------------

    private static void entity(Class<?> type, String fields) { ENTITY.add(new Rule(type, parse(fields))); }

    private static void item(Class<?> type, String fields) { ITEM.add(new Rule(type, parse(fields))); }

    private static void block(Class<?> type, String fields) { BLOCK.add(new Rule(type, parse(fields))); }

    private static void macro(String name, String type) {
        var p = new Parser(type);
        MACROS.put(name, p.type());
    }

    static Shape parse(String fields) {
        var p = new Parser(fields);
        var shape = p.fields('\0');
        if (p.at < p.src.length()) throw new IllegalArgumentException("Bad schema at " + p.at + ": " + fields);
        return shape;
    }

    /** Reads the table syntax; a mistake in the table fails when the class loads, so tests catch it. */
    private static final class Parser {
        final String src;
        int at;

        Parser(String src) { this.src = src; }

        char peek() { return at < src.length() ? src.charAt(at) : '\0'; }

        void expect(char c) {
            if (peek() != c) throw new IllegalArgumentException("Expected " + c + " at " + at + ": " + src);
            at++;
        }

        String word() {
            int start = at;
            while (at < src.length() && (Character.isLetterOrDigit(src.charAt(at)) || "_.-@".indexOf(src.charAt(at)) >= 0)) at++;
            if (start == at) throw new IllegalArgumentException("Expected a name at " + at + ": " + src);
            return src.substring(start, at);
        }

        Shape fields(char end) {
            var out = new ArrayList<Field>();
            while (true) {
                while (peek() == ' ') at++;
                if (peek() == end) break;
                out.add(field());
            }
            return new Shape(List.copyOf(out));
        }

        Field field() {
            int rank = 1;
            boolean flatten = false;
            if (peek() == '^') { rank = 0; at++; }
            else if (peek() == '~') { rank = 2; at++; }
            else if (peek() == '*') { flatten = true; at++; }
            String name = word();
            expect(':');
            Type type = type();
            String fallback = null;
            if (peek() == '=') {
                at++;
                int start = at;
                while (at < src.length() && " }]".indexOf(src.charAt(at)) < 0) at++;
                fallback = src.substring(start, at);
            }
            return new Field(name, type, rank, flatten, fallback);
        }

        Type type() {
            char c = peek();
            if (c == '{') {
                at++;
                var shape = fields('}');
                expect('}');
                return Type.compound(shape);
            }
            if (c == '[') {
                at++;
                Type element = type();
                expect(']');
                String labels = null;
                int size = 0, lo = 0, hi = 0;
                if (peek() == '#') { at++; labels = word(); }
                else if (peek() == '*') { at++; size = Integer.parseInt(word()); }
                else if (peek() == '%') {
                    at++;
                    String range = word();
                    int dash = range.indexOf('-');
                    if (dash < 0) hi = Integer.parseInt(range);
                    else { lo = Integer.parseInt(range.substring(0, dash)); hi = Integer.parseInt(range.substring(dash + 1)); }
                }
                return new Type(Kind.LIST, null, element, null, labels, size, lo, hi);
            }
            if (c == '$') {
                at++;
                String name = word();
                Type t = MACROS.get(name);
                if (t == null) throw new IllegalArgumentException("Unknown shape $" + name);
                return t;
            }
            String w = word();
            if (w.startsWith("id@")) return Type.id(w.substring(3));
            if (w.equals("riders")) return new Type(Kind.RIDERS, null, null, "mob", null, 0, 0, 0);
            return Type.of(switch (w) {
                case "bool" -> Kind.BOOL;
                case "byte" -> Kind.BYTE;
                case "short" -> Kind.SHORT;
                case "int" -> Kind.INT;
                case "long" -> Kind.LONG;
                case "float" -> Kind.FLOAT;
                case "double" -> Kind.DOUBLE;
                case "str" -> Kind.STRING;
                case "text" -> Kind.TEXT;
                case "uuid" -> Kind.UUID;
                case "ints" -> Kind.INTS;
                case "item" -> Kind.ITEM;
                case "any" -> Kind.ANY;
                default -> throw new IllegalArgumentException("Unknown type " + w + ": " + src);
            });
        }
    }
}
