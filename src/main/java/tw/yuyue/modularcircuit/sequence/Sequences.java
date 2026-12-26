package tw.yuyue.modularcircuit.sequence;

import java.util.*;
import net.fabricmc.fabric.api.event.client.player.ClientPlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.KeyboardInput;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.*;
import tw.yuyue.modularcircuit.api.*;

public final class Sequences {
    private Sequences() {}
    static final int LIMIT=Integer.MAX_VALUE;
    enum Kind { USE, PLACE, BREAK, MOVE }
    record Step(int gt,Kind kind,int x,int y,int z,Direction face,double u,double v,double w,
                float yaw,float pitch,Hand hand,String block,String item,boolean sneak,
                double px,double py,double pz,int slot,boolean jump,boolean sprint,boolean flying,String fingerprint) {
        Vec3d feet() { return new Vec3d(px,py,pz); }
        BlockPos pos() { return new BlockPos(x,y,z); }
    }

    static StepStore steps=new StepStore();
    static boolean recording, playing, loop, relative;
    static int cursor, speed=2;
    static int generation;
    static final double[] rates={.25,.5,1,2,4};
    static String file="sequence";
    private static BlockPos origin, offset;
    private static ClientWorld session;
    private static boolean single, aimed;
    private static double wait;
    private static long clock, previous;
    private static long retryAt;
    private static int retries;
    private static Receipt pending;
    private static boolean unverified;
    private record Receipt(int sequence, long sentAt, BlockPos target, BlockState before, BlockState adjacent) {}

    static void storageError() { clear();notice("error"); }
    private static boolean dispatching;
    private static final Setting<Integer> cap=Setting.integer("limit",2048,1,LIMIT);
    private static final Setting<Boolean> autoSlot=Setting.bool("auto_select",true);
    private static final Setting<Boolean> strictItem=Setting.bool("strict_item",true);
    private static final Setting<Boolean> autoFly=Setting.bool("auto_fly",true);
    private static final Setting<Boolean> movement=Setting.bool("movement",true);
    private static Step initial, last, driving;
    private static int movingTicks;
    private static boolean alignSneak, flightRequired;
    private static long lastMoveTick;

    public static void register(FeatureRegistrar registrar) {
        registrar.register(new ScreenProvider() {
            public String id() { return "sequence_replay"; }
            public String category() { return "features"; }
            public boolean requiresWorld() { return true; }
            public List<String> triggerModes() { return List.of("press","release","double"); }
            public List<Setting<?>> settings() { return List.of(cap,movement,autoFly,autoSlot,strictItem); }
            public Screen createScreen(Screen parent) {
                pause();
                if (recording) {
                    try { sampleMovement(true); notice("saved",steps.size()); }
                    catch (java.io.UncheckedIOException e) { storageError(); }
                }
                recording=false;
                return new SequenceScreen(parent);
            }
        });
        UseBlockCallback.EVENT.register((player,world,hand,hit)->{
            if (world==session && player==mc().player && recording && !dispatching) try {
                // A single use can fall through from the main hand to the off hand.
                if (hand==Hand.OFF_HAND && !steps.isEmpty() && previous==clock) {
                    var last=steps.get(steps.size()-1);
                    if (last.kind!=Kind.BREAK && last.kind!=Kind.MOVE && last.hand==Hand.MAIN_HAND && last.pos().equals(hit.getBlockPos())) {
                        previous-=last.gt;
                        steps.remove(steps.size()-1);
                    }
                }
                capture(player.getStackInHand(hand).getItem() instanceof BlockItem?Kind.PLACE:Kind.USE,
                        hit,hand,world.getBlockState(hit.getBlockPos()));
            } catch (java.io.UncheckedIOException e) { storageError(); }
            return ActionResult.PASS;
        });
        ClientPlayerBlockBreakEvents.AFTER.register((world,player,pos,state)->{
            if (world!=session || player!=mc().player || !recording || dispatching) return;
            var hit=mc().crosshairTarget instanceof BlockHitResult h && h.getBlockPos().equals(pos)
                    ? h : new BlockHitResult(pos.toCenterPos(),Direction.UP,pos,false);
            try { capture(Kind.BREAK,hit,Hand.MAIN_HAND,state); }
            catch (java.io.UncheckedIOException e) { storageError(); }
        });

    }

    static void record() {
        if (SequenceFile.busy() || steps.size()>=cap.get() || playing || mc().world==null) { notice("busy"); return; }
        recording=true;
        session=mc().world;
        previous=clock;
        cursor=0;
        offset=null;
        if (steps.isEmpty()) origin=mc().player.getBlockPos();
        last=initial=waypoint(0);
        lastMoveTick=clock;
        notice("recording",steps.size());
    }

    static MinecraftClient mc() { return MinecraftClient.getInstance(); }
    private static void notice(String key,Object... args) {
        if (mc().player!=null) mc().player.sendMessage(Text.translatable("mc.ui.seq_"+key,args),true);
    }

    private static void capture(Kind kind,BlockHitResult hit,Hand hand,BlockState state) {
        var player=mc().player;
        if (!recording || session!=mc().world || player==null || player.isSpectator() || steps.size()>=cap.get()) return;
        var pos=hit.getBlockPos();
        var point=hit.getPos().subtract(Vec3d.of(pos));

        int delta=steps.isEmpty()?0:(int)Math.min(72000,Math.max(0,clock-previous));
        previous=clock;
        steps.add(new Step(delta,kind,pos.getX(),pos.getY(),pos.getZ(),hit.getSide(),
                MathHelper.clamp(point.x,0,1),MathHelper.clamp(point.y,0,1),MathHelper.clamp(point.z,0,1),
                MathHelper.wrapDegrees(player.getYaw()),player.getPitch(),hand,Registries.BLOCK.getId(state.getBlock()).toString(),
                Registries.ITEM.getId(player.getStackInHand(hand).getItem()).toString(),player.isSneaking(),
                player.getX(),player.getY(),player.getZ(),player.getInventory().selectedSlot,
                player.input.jumping,player.isSprinting(),player.getAbilities().flying,fingerprint(player.getStackInHand(hand))));
        last=steps.get(steps.size()-1);
        lastMoveTick=clock;
        if (steps.size()>=cap.get()) recording=false;
        notice(recording?"recording":"saved",steps.size());
    }

    private static Step waypoint(int gt) {
        var p=mc().player;
        var b=p.getBlockPos();
        return new Step(gt,Kind.MOVE,b.getX(),b.getY(),b.getZ(),Direction.UP,0,0,0,
            MathHelper.wrapDegrees(p.getYaw()),p.getPitch(),Hand.MAIN_HAND,"minecraft:air",
            Registries.ITEM.getId(p.getMainHandStack().getItem()).toString(),p.isSneaking(),
            p.getX(),p.getY(),p.getZ(),p.getInventory().selectedSlot,p.input.jumping,p.isSprinting(),p.getAbilities().flying,
            fingerprint(p.getMainHandStack()));
    }

    private static void sampleMovement(boolean flush) {
        var p=mc().player;
        if (!movement.get() || p==null || p.hasVehicle() || !recording || session!=mc().world) return;
        double d=p.getPos().squaredDistanceTo(last.feet());
        boolean changed=p.getInventory().selectedSlot!=last.slot || p.input.jumping!=last.jump
                || p.isSneaking()!=last.sneak || p.getAbilities().flying!=last.flying;
        if (!changed && d<.20 && (d<.0064 || !flush && clock-lastMoveTick<5)) return;
        if (steps.size()>=cap.get()) { recording=false;return; }
        if (steps.isEmpty() && cap.get()>1) steps.add(initial);
        last=waypoint((int)Math.min(72000,clock-previous));
        steps.add(last);
        previous=lastMoveTick=clock;
        if (steps.size()>=cap.get()) {recording=false;notice("saved",steps.size());}
    }

    static void pause() {
        driving=null;
        movingTicks=0;
        alignSneak=false;
        flightRequired=false;
        playing=false;
        aimed=false;
        pending=null;
        retries=0;
        retryAt=0;
    }
    public static void clear() {
        SequenceFile.cancel();
        generation++;
        pause();
        recording=false;
        cursor=0;
        offset=null;
        session=null;
    }
    static void replace(BlockPos start,List<Step> list) {
        clear();
        origin=start;
        steps.clear();
        steps=list instanceof StepStore tape ? tape : new StepStore();
    }
    static BlockPos start() { return origin; }

    static void play(boolean step) {
        if (SequenceFile.busy() || steps.isEmpty() || recording || mc().world==null || mc().player==null) return;
        if (cursor>=steps.size()) cursor=0;
        if (offset==null || cursor==0)
            offset=relative ? mc().player.getBlockPos().subtract(origin) : BlockPos.ORIGIN;
        single=step;
        session=mc().world;
        playing=true;
        aimed=false;
        wait=0;
        unverified=false;
        notice("running",cursor+1,steps.size());
    }

    // Submit changed aim and selected slot through the next ordinary player tick.
    private static void prepare(Step s) {
        var player=mc().player;
        player.setYaw(s.yaw);
        player.setPitch(s.pitch);
        // Small position corrections by the server can move the original ray off a narrow face.
        var pos=s.pos().add(offset);
        double reach=mc().interactionManager.getReachDistance();
        if (!hits(s,pos,reach)) {
            var delta=Vec3d.of(pos).add(s.u,s.v,s.w).subtract(player.getEyePos());
            if (delta.lengthSquared()<=reach*reach) {
                player.setYaw((float)Math.toDegrees(Math.atan2(-delta.x,delta.z)));
                player.setPitch((float)Math.toDegrees(Math.atan2(-delta.y,delta.horizontalLength())));
            }
        }
        select(s);
        aimed=true;
    }

    private static void select(Step s) {
        if (!autoSlot.get() || s.hand!=Hand.MAIN_HAND) return;
        var inv=mc().player.getInventory();
        for (int i=-1;i<9;i++) {
            int index=i==-1?s.slot:i;
            if (index>=0 && matches(s,inv.getStack(index))) {
                inv.selectedSlot=index;
                return;
            }
            if (i==-1 && matches(s)) return;
        }
    }

    // Apply only a single vanilla input frame. Never set the player's position or send movement packets.
    public static void drive(KeyboardInput in,float slow) {
        if (!playing || !movement.get()) return;
        var client=mc();
        var p=client.player;
        if (p==null || p.input!=in || client.world!=session || client.currentScreen!=null
                || !client.isWindowFocused() || !p.isAlive() || client.getNetworkHandler()==null
                || !client.getNetworkHandler().getConnection().isOpen()) return;
        if (in.movementForward!=0 || in.movementSideways!=0 || in.jumping || in.sneaking && !alignSneak) {
            pause();notice("paused");return;
        }
        if (flightRequired && !p.getAbilities().allowFlying) {
            pause();notice("flight",cursor+1);return;
        }
        var step=driving;
        if (step==null) { if (alignSneak) in.sneaking=true; return; }
        Vec3d delta=step.feet().add(Vec3d.of(offset)).subtract(p.getPos());
        double horizontal=delta.horizontalLength();
        boolean fly=p.getAbilities().flying;
        double yaw=Math.toRadians(p.getYaw());
        double gain=Math.min(1.0,horizontal*(fly?2:4))*slow/Math.max(.001,horizontal);
        in.movementForward=(float)((delta.z*Math.cos(yaw)-delta.x*Math.sin(yaw))*gain);
        in.movementSideways=(float)((delta.x*Math.cos(yaw)+delta.z*Math.sin(yaw))*gain);
        in.pressingForward=in.movementForward>.01;
        in.pressingBack=in.movementForward<-.01;
        in.pressingLeft=in.movementSideways>.01;
        in.pressingRight=in.movementSideways<-.01;
        double vertical=delta.y-p.getVelocity().y*1.5;
        in.sneaking=fly ? vertical<-.14 : step.sneak;
        in.jumping=fly ? vertical>.14 : p.isOnGround() && (step.jump || delta.y>.45);
        if (step.sprint && in.movementForward>.8 && !in.sneaking
                && (p.getAbilities().allowFlying || p.getHungerManager().getFoodLevel()>6)) p.setSprinting(true);
    }

    private static boolean approach(Step s) {
        if (!movement.get() || s.slot<0) return true;
        if (autoSlot.get() && s.hand==Hand.MAIN_HAND) {
            select(s);
            if (!matches(s)) {
                retryOrPause("item_mismatch");
                return false;
            }
        }
        var p=mc().player;
        var to=s.feet().add(Vec3d.of(offset));
        var delta=to.subtract(p.getPos());
        alignSneak=s.sneak;
        if (delta.lengthSquared()>64 || !session.isChunkLoaded(BlockPos.ofFloored(to)) || p.hasVehicle()
                || ++movingTicks>100) {
            pause();notice("blocked",cursor+1);return false;
        }
        var abilities=p.getAbilities();
        flightRequired=s.flying;
        if (s.flying && !abilities.allowFlying) {
            pause();notice("flight",cursor+1);return false;
        }
        if (s.flying && !abilities.flying) {
            if (!autoFly.get()) {pause();notice("flight",cursor+1);return false;}
            abilities.flying=true;
            p.sendAbilitiesUpdate();
        }
        // Leave flight enabled over a drop. Only return to walking on solid ground.
        if (!s.flying && abilities.flying && p.isOnGround() && autoFly.get()) {
            abilities.flying=false;
            p.sendAbilitiesUpdate();
        }
        boolean point=s.kind==Kind.MOVE;
        if (delta.horizontalLength()>(point?.24:.16) || Math.abs(delta.y)>(point?.36:.24)) {
            driving=s;
            p.setYaw(s.yaw);
            p.setPitch(s.pitch);
            return false;
        }
        driving=null;
        movingTicks=0;
        return true;
    }

    /** Whether a recording or replay is running; automation must not insert input meanwhile. */
    public static boolean active() { return playing || recording; }

    public static void tick(MinecraftClient client) {
        try { advance(client); }
        catch (java.io.UncheckedIOException e) { storageError(); }
    }

    private static void advance(MinecraftClient client) {
        if (!client.isPaused()) clock++;
        if (!playing && !recording) return;
        var player=client.player;
        if (client.world!=session || player==null || !player.isAlive() || player.isSpectator()
                || client.interactionManager==null || !client.isWindowFocused()
                || client.getNetworkHandler()==null || !client.getNetworkHandler().getConnection().isOpen()) { clear();return; }
        if (recording && client.currentScreen==null && !client.isPaused()) sampleMovement(false);
        if (!playing) return;
        if (flightRequired && !player.getAbilities().allowFlying) {
            pause();notice("flight",cursor+1);return;
        }
        var channel=(ActionReceipt)session;
        if (pending!=null) {
            verify(client,channel);
            return;
        }
        if (client.currentScreen!=null) { pause();notice("paused");return; }
        if (client.isPaused() || clock<retryAt) return;
        var s=steps.get(cursor);
        var target=s.pos().add(offset);
        if (!aimed) {
            if (wait>1) { wait--;return; }
            if (!approach(s)) return;
            if (s.kind==Kind.MOVE) {
                if (movement.get()) {
                    player.setYaw(s.yaw);
                    player.setPitch(s.pitch);
                }
                complete(client,0);
                return;
            }
            prepare(s);
            return;
        }
        // Only retry before interacting. A delayed or missing receipt must never duplicate a click.
        if (!session.isChunkLoaded(target) || player.isUsingItem() || !matches(s)
                || !Registries.BLOCK.getId(session.getBlockState(target).getBlock()).toString().equals(s.block)) {
            retryOrPause(matches(s)?"mismatch":"item_mismatch");
            return;
        }
        if (flightRequired && !player.getAbilities().flying) {
            pause();notice("flight",cursor+1);return;
        }
        if (player.isSneaking()!=s.sneak) { pause();notice("sneak",cursor+1);return; }
        if (!hits(s,target,client.interactionManager.getReachDistance())) { pause();notice("aim",cursor+1);return; }
        var before=session.getBlockState(target);
        var adjacent=session.getBlockState(target.offset(s.face));
        int previousSequence=channel.modularCircuit$sent();
        dispatching=true;
        boolean ok;
        try { ok=perform(s,target); }
        finally { dispatching=false; }
        int sent=channel.modularCircuit$sent();
        if (sent==previousSequence || !ok) {pause();notice("mismatch",cursor+1);return;}
        pending=new Receipt(sent,clock,target,before,adjacent);
    }

    private static void verify(MinecraftClient client,ActionReceipt channel) {
        var receipt=pending;
        long elapsed=clock-receipt.sentAt;
        if (channel.modularCircuit$acknowledged()-receipt.sequence<0) {
            if (elapsed>=100) {pause();notice("timeout",cursor+1);}
            else if (elapsed==20) notice("waiting",cursor+1);
            return;
        }
        var s=steps.get(cursor);
        var pos=receipt.target;
        var after=session.getBlockState(pos);
        boolean changed=after!=receipt.before;
        // A vanilla acknowledgement only covers processing. Check synchronized state separately.
        boolean valid=session.isChunkLoaded(pos) && switch (s.kind) {
            case MOVE -> false;
            case BREAK -> after.getBlock()!=receipt.before.getBlock();
            case PLACE -> {
                var adjacent=pos.offset(s.face);
                var neighbor=session.getBlockState(adjacent);
                // A stack can be consumed before the response arrives.
                var block=Registries.ITEM.get(new net.minecraft.util.Identifier(s.item));
                boolean placed=block instanceof BlockItem bi && (changed && after.isOf(bi.getBlock())
                        || session.isChunkLoaded(adjacent) && neighbor!=receipt.adjacent && neighbor.isOf(bi.getBlock()));
                if (!placed && changed) unverified=true;
                yield placed || changed;
            }
            case USE -> {
                if (receipt.before.getBlock() instanceof net.minecraft.block.LeverBlock)
                    yield after.isOf(receipt.before.getBlock()) && after.get(net.minecraft.block.LeverBlock.POWERED)
                            !=receipt.before.get(net.minecraft.block.LeverBlock.POWERED);
                if (receipt.before.getBlock() instanceof net.minecraft.block.ButtonBlock) yield changed;
                if (!changed && elapsed<12) yield false;
                if (!changed) unverified=true;
                yield true;
            }
        };
        if (!valid) {
            if (elapsed>=100) {pause();notice("rejected",cursor+1);}
            return;
        }
        complete(client,elapsed);
    }

    private static void complete(MinecraftClient client,long elapsed) {
        pending=null;
        retries=0;
        retryAt=0;
        cursor++;
        aimed=false;
        if (cursor==steps.size()) {
            if (!loop || single || unverified) {pause();notice(unverified?"processed":"done");return;}
            cursor=0;
        }
        if (single || client.currentScreen!=null || unverified) {pause();notice(unverified?"processed":"paused");return;}
        wait=Math.max(0,steps.get(cursor).gt/rates[speed]-elapsed-1);
        var next=steps.get(cursor);
        if (wait==0 && next.kind!=Kind.MOVE && approach(next)) prepare(next);
    }

    private static void retryOrPause(String reason) {
        driving=null;
        alignSneak=false;
        if (retries<3) {
            retryAt=clock+(2L<<retries++);
            aimed=false;
            notice("retry",retries);
        } else { pause();notice(reason,cursor+1); }
    }

    // Counts can change after each placement. Keep a digest of sorted SNBT, never raw book or container data.
    private static String fingerprint(ItemStack stack) {
        var nbt=stack.getNbt();
        if (nbt==null || nbt.isEmpty()) return "-";
        try {
            var hash=java.security.MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(hash.digest(nbt.asString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static boolean matches(Step s,ItemStack stack) {
        return Registries.ITEM.getId(stack.getItem()).toString().equals(s.item)
                && (!strictItem.get() || s.fingerprint.isEmpty() || s.fingerprint.equals(fingerprint(stack)));
    }

    private static boolean matches(Step s) {
        return matches(s,mc().player.getStackInHand(s.hand));
    }

    static boolean idOnly() { return !strictItem.get() || steps.hasLegacy(); }

    private static boolean hits(Step s,BlockPos pos,double reach) {
        HitResult aim=mc().player.raycast(reach,1,false);
        return aim instanceof BlockHitResult h && h.getType()==HitResult.Type.BLOCK
                && pos.equals(h.getBlockPos()) && h.getSide()==s.face;
    }

    private static boolean perform(Step s,BlockPos pos) {
        var player=mc().player;
        var controls=mc().interactionManager;
        if (!session.isChunkLoaded(pos) || !session.getWorldBorder().contains(pos) || !matches(s)
                || player.isSneaking()!=s.sneak || player.isUsingItem()) return false;
        var state=session.getBlockState(pos);
        if (state.isAir() || !Registries.BLOCK.getId(state.getBlock()).toString().equals(s.block)) return false;
        var point=Vec3d.of(pos).add(s.u,s.v,s.w);
        double reach=controls.getReachDistance();
        if (player.getEyePos().distanceTo(point)>reach) return false;
        if (!hits(s,pos,reach)) return false;
        if (s.kind==Kind.BREAK) {
            if (!player.isCreative() && state.calcBlockBreakingDelta(player,session,pos)<1) return false;
            if (!controls.attackBlock(pos,s.face)) return false;
            if (controls.isBreakingBlock()) {controls.cancelBlockBreaking();return false;}
            player.swingHand(s.hand);
            return session.getBlockState(pos).getBlock()!=state.getBlock();
        }
        var result=controls.interactBlock(player,s.hand,new BlockHitResult(point,s.face,pos,false));
        if (result.shouldSwingHand()) player.swingHand(s.hand);
        return result!=ActionResult.FAIL;
    }
}
