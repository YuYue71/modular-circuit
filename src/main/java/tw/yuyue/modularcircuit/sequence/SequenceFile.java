package tw.yuyue.modularcircuit.sequence;

import com.google.gson.Gson;
import com.google.gson.stream.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import static tw.yuyue.modularcircuit.sequence.Sequences.*;

final class SequenceFile {
    private static SequenceFile active;
    private static final long RESERVE=256L*1024*1024;
    private enum State { WORKING, CANCELLED, COMMITTING }
    private final java.util.concurrent.atomic.AtomicReference<State> state=
            new java.util.concurrent.atomic.AtomicReference<>(State.WORKING);
    private final boolean load;
    private final String name=file;
    private final StepStore tape;
    private BlockPos origin;
    private volatile int completed;
    private volatile long free=-1;

    private SequenceFile(boolean load) {
        this.load=load;
        tape=load?new StepStore():steps;
        origin=start();
    }

    static boolean busy() { return active!=null; }
    static void cancel() {
        if (active!=null) active.state.compareAndSet(State.WORKING,State.CANCELLED);
    }

    static Text progress() {
        return Text.translatable("mc.ui.seq_"+(active.load?"reading":"writing"),
                active.completed,active.free<0?"...":active.free/(1024*1024));
    }

    // Until completion the worker exclusively owns the tape, including its page cache.
    static void begin(boolean load) {
        if (busy() || recording || playing) throw new IllegalStateException();
        var client=mc();
        var world=client.world;
        var job=new SequenceFile(load);
        var worker=new Thread(()->{
            String result;
            try {
                job.process();
                result=load?"loaded":"exported";
            } catch (LowSpace e) { result="low_space"; }
            catch (Exception e) { result="error"; }
            String status=result;
            client.execute(()->{
                if (client.world!=world) cancel();
                active=null;
                boolean cancelled=job.state.get()==State.CANCELLED;
                if (load) {
                    if (cancelled || !status.equals("loaded")) job.tape.clear();
                    else replace(job.origin,job.tape);
                }
                String message=cancelled?"cancelled":status;
                if (client.currentScreen instanceof SequenceScreen screen) screen.finished(message);
                else if (client.player!=null)
                    client.player.sendMessage(Text.translatable("mc.ui.seq_"+message),true);
            });
        },"Modular Circuit sequence I/O");
        worker.setDaemon(true);
        active=job;
        try { worker.start(); }
        catch (RuntimeException e) { active=null;throw e; }
    }

    private static final class LowSpace extends IOException {}
    private void checkSpace(Path dir) throws IOException {
        free=dir.toFile().getUsableSpace();
        if (free>0 && free<RESERVE) throw new LowSpace();
    }

    private void checkpoint() throws IOException {
        if (state.get()==State.CANCELLED) throw new InterruptedIOException();
    }

    private static final Gson GSON=new Gson();
    private static final Set<String> V1=Set.of("gt","kind","x","y","z","face","u","v","w","yaw","pitch",
            "hand","block","item","sneak");
    private static final Set<String> MOVEMENT=Set.of("px","py","pz","slot","jump","sprint","flying");
    private static final Pattern DIGEST=Pattern.compile("[0-9a-f]{64}");
    private static final Pattern ID=Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    private void process() throws IOException {
        checkpoint();
        if (!name.matches("[a-zA-Z0-9_-]{1,40}") || name.matches("(?i)CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9]"))
            throw new IOException();
        Path base=FabricLoader.getInstance().getConfigDir().resolve("modular_circuit");
        Path dir=base.resolve("sequences");
        Files.createDirectories(dir);
        Path path=dir.resolve(name+".json");
        if (Files.isSymbolicLink(dir) || Files.isSymbolicLink(path)) throw new IOException();
        if (!load) {
            checkSpace(dir);
            if (tape.isEmpty() || Files.exists(path,LinkOption.NOFOLLOW_LINKS)) throw new IOException();
            Path tmp=Files.createTempFile(dir,"sequence-",".part");
            try {
                try (var out=new JsonWriter(Files.newBufferedWriter(tmp))) {
                    var p=origin;
                    out.beginObject().name("version").value(3).name("x").value(p.getX())
                        .name("y").value(p.getY()).name("z").value(p.getZ()).name("actions").beginArray();
                    var adapter=GSON.getAdapter(Step.class);
                    for (var s:tape) {
                        checkpoint();
                        adapter.write(out,s);
                        if ((++completed&2047)==0) checkSpace(dir);
                    }
                    out.endArray().endObject();
                }
                // Cancellation wins until the completed file is ready to publish.
                if (!state.compareAndSet(State.WORKING,State.COMMITTING)) throw new InterruptedIOException();
                Files.move(tmp,path);
            } finally { Files.deleteIfExists(tmp); }
            return;
        }
        if (!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) throw new IOException();
        var temp=Path.of(System.getProperty("java.io.tmpdir"));
        checkSpace(temp);
        try (var in=new JsonReader(new BoundedTokens(Files.newBufferedReader(path)))) {
            origin=read(in,tape,temp);
        }
    }

    // Bound individual strings, not the entire tape. Field names, enums and identifiers
    // contain no escaped characters. JsonReader reads via Reader.read(char[],int,int).
    private static final class BoundedTokens extends FilterReader {
        private int length;
        private boolean quoted;
        BoundedTokens(Reader in) { super(in); }
        @Override public int read(char[] b,int off,int len) throws IOException {
            int n=super.read(b,off,len);
            for (int i=off;i<off+n;i++) {
                if (b[i]=='"') {quoted=!quoted;length=0;}
                else if (quoted && (++length>2048 || b[i]=='\\')) throw new IOException("Invalid string");
            }
            return n;
        }
    }

    private BlockPos read(JsonReader in,StepStore pending,Path temp) throws IOException {
        // JSON object order is arbitrary. If actions come first, infer their schema
        // from the first complete row and verify it against the header at the end.
        int version=0,schema=0,x=0,y=0,z=0;
        Set<String> seen=new HashSet<>();
        in.beginObject();
        while (in.hasNext()) {
            String key=in.nextName();
            if (!seen.add(key)) throw new IOException();
            switch (key) {
                case "version" -> version=integer(in);
                case "x" -> x=integer(in);
                case "y" -> y=integer(in);
                case "z" -> z=integer(in);
                case "actions" -> {
                    in.beginArray();
                    while (in.hasNext()) {
                        checkpoint();
                        if (pending.size()==Integer.MAX_VALUE) throw new IOException();
                        schema=readStep(in,pending,schema==0?version:schema);
                        if ((++completed&2047)==0) checkSpace(temp);
                    }
                    in.endArray();
                }
                default -> throw new IOException();
            }
        }
        in.endObject();
        if (in.peek()!=JsonToken.END_DOCUMENT || seen.size()!=5 || version!=schema || !valid(x,y,z) || pending.isEmpty())
            throw new IOException();
        return new BlockPos(x,y,z);
    }

    private static int readStep(JsonReader in,StepStore pending,int schema) throws IOException {
        int gt=0,x=0,y=0,z=0,slot=-1;
        double u=0,v=0,w=0,yaw=0,pitch=0,px=0,py=0,pz=0;
        Kind kind=null;
        Direction face=null;
        Hand hand=null;
        String block=null,item=null,fingerprint="";
        boolean sneak=false,jump=false,sprint=false,flying=false;
        Set<String> seen=new HashSet<>();
        in.beginObject();
        while (in.hasNext()) {
            String key=in.nextName();
            if (!seen.add(key)) throw new IOException();
            switch (key) {
                case "gt" -> gt=integer(in);
                case "kind" -> kind=Kind.valueOf(string(in));
                case "x" -> x=integer(in);
                case "y" -> y=integer(in);
                case "z" -> z=integer(in);
                case "face" -> face=Direction.valueOf(string(in));
                case "u" -> u=number(in);
                case "v" -> v=number(in);
                case "w" -> w=number(in);
                case "yaw" -> yaw=number(in);
                case "pitch" -> pitch=number(in);
                case "hand" -> hand=Hand.valueOf(string(in));
                case "block" -> block=string(in);
                case "item" -> item=string(in);
                case "fingerprint" -> fingerprint=string(in);
                case "sneak" -> sneak=in.nextBoolean();
                case "px" -> px=number(in);
                case "py" -> py=number(in);
                case "pz" -> pz=number(in);
                case "slot" -> slot=integer(in);
                case "jump" -> jump=in.nextBoolean();
                case "sprint" -> sprint=in.nextBoolean();
                case "flying" -> flying=in.nextBoolean();
                default -> throw new IOException();
            }
        }
        in.endObject();
        int format=seen.contains("fingerprint")?3:seen.size()==V1.size()?1:2;
        if ((schema!=0 && schema!=format) || !seen.containsAll(V1) || (format>=2 && !seen.containsAll(MOVEMENT))
                || !(fingerprint.isEmpty() || fingerprint.equals("-") || DIGEST.matcher(fingerprint).matches())
                || !valid(x,y,z) || gt<0 || gt>72000 || !unit(u) || !unit(v) || !unit(w)
                || !(Math.abs(pitch)<=90) || !(Math.abs(yaw)<=180)
                || !ID.matcher(item).matches() || !ID.matcher(block).matches()) throw new IOException();
        // A v2 export may contain old actions followed by newly recorded movement.
        if (slot==-1) {
            if (kind==Kind.MOVE || px!=0 || py!=0 || pz!=0 || jump || sprint || flying) throw new IOException();
        } else {
            if (slot<0 || slot>8 || !valid(px,py,pz)) throw new IOException();
            if (kind==Kind.MOVE && (u!=0 || v!=0 || w!=0 || x!=Math.floor(px) || y!=Math.floor(py)
                    || z!=Math.floor(pz))) throw new IOException();
        }
        pending.add(new Step(gt,kind,x,y,z,face,u,v,w,(float)yaw,(float)pitch,hand,block,item,sneak,
                px,py,pz,slot,jump,sprint,flying,fingerprint));
        return format;
    }

    private static int integer(JsonReader in) throws IOException {
        if (in.peek()!=JsonToken.NUMBER) throw new IOException();
        return Integer.parseInt(in.nextString());
    }
    private static String string(JsonReader in) throws IOException {
        if (in.peek()!=JsonToken.STRING) throw new IOException();
        return in.nextString();
    }
    private static double number(JsonReader in) throws IOException {
        if (in.peek()!=JsonToken.NUMBER) throw new IOException();
        return in.nextDouble();
    }
    private static boolean valid(double x,double y,double z) {
        return Math.abs(x)<=30000000 && Math.abs(z)<=30000000 && Math.abs(y)<4096;
    }
    private static boolean unit(double v) {return v>=0 && v<=1;}
}
