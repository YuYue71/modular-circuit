package tw.yuyue.modularcircuit.sequence;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.CRC32;
import java.util.zip.CheckedOutputStream;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Direction;
import static java.nio.file.StandardOpenOption.*;
import static tw.yuyue.modularcircuit.sequence.Sequences.*;

/** Single-owner tape. Export borrows exclusive access until client-thread completion. Only the recording tail and one playback page stay resident. */
final class StepStore extends AbstractList<Step> {
    private static final int PAGE=2048;
    private Step[] tail=new Step[PAGE], cache;
    private int cached=-1, pages, count, legacy;
    boolean hasLegacy() { return legacy!=0; }
    private long[] offsets=new long[16];
    private FileChannel data;

    @Override public int size() { return count; }

    @Override public Step get(int i) {
        Objects.checkIndex(i,count);
        return (i/PAGE==pages ? tail : page(i/PAGE))[i%PAGE];
    }

    @Override public boolean add(Step step) {
        Objects.requireNonNull(step);
        if (count==Integer.MAX_VALUE) throw new IllegalStateException("Tape full");
        if (count-pages*PAGE==PAGE) spill();
        tail[count%PAGE]=step;
        if (step.fingerprint().isEmpty()) legacy++;
        count++;
        modCount++;
        return true;
    }

    // Off-hand interactions can replace a main-hand attempt at the same tick.
    @Override public Step remove(int i) {
        if (i!=count-1) throw new UnsupportedOperationException();
        Step old=get(i);
        if (i/PAGE<pages) {
            tail=cache;
            cached=-1;
            cache=null;
            pages--;
        }
        tail[i%PAGE]=null;
        if (old.fingerprint().isEmpty()) legacy--;
        count--;
        modCount++;
        return old;
    }

    @Override public void clear() {
        if (data!=null) {
            try { data.close(); }
            catch (IOException ignored) { /* DELETE_ON_CLOSE is also applied at process exit. */ }
        }
        data=null;
        cache=null;
        cached=-1;
        pages=count=legacy=0;
        offsets=new long[16];
        Arrays.fill(tail,null);
        modCount++;
    }

    private void spill() {
        try {
            var dir=Path.of(System.getProperty("java.io.tmpdir"));
            long free=dir.toFile().getUsableSpace();
            if (free>0 && free<256L*1024*1024) throw new IOException("Low space for tape");
            if (data==null) {
                var tmp=dir.resolve("mc-tape-"+UUID.randomUUID()+".tmp");
                data=FileChannel.open(tmp,CREATE_NEW,READ,WRITE,DELETE_ON_CLOSE);
            }
            var bytes=new ByteArrayOutputStream(PAGE*160);
            var checksum=new CRC32();
            var out=new DataOutputStream(new CheckedOutputStream(bytes,checksum));
            for (var s:tail) {
                out.writeInt(s.gt());out.writeUTF(s.kind().name());
                out.writeInt(s.x());out.writeInt(s.y());out.writeInt(s.z());
                out.writeUTF(s.face().name());
                out.writeDouble(s.u());out.writeDouble(s.v());out.writeDouble(s.w());
                out.writeFloat(s.yaw());out.writeFloat(s.pitch());
                out.writeUTF(s.hand().name());out.writeUTF(s.block());out.writeUTF(s.item());
                out.writeBoolean(s.sneak());
                out.writeDouble(s.px());out.writeDouble(s.py());out.writeDouble(s.pz());
                out.writeInt(s.slot());out.writeBoolean(s.jump());out.writeBoolean(s.sprint());out.writeBoolean(s.flying());
                out.writeUTF(s.fingerprint());
            }
            out.writeInt((int)checksum.getValue());
            var buffer=ByteBuffer.wrap(bytes.toByteArray());
            data.position(offsets[pages]);
            while (buffer.hasRemaining()) if (data.write(buffer)<=0) throw new IOException("Short write");
            // Publish only a complete page. A failed append keeps the previous tape readable.
            if (pages+1==offsets.length) offsets=Arrays.copyOf(offsets,offsets.length*2);
            offsets[pages+1]=data.position();
            pages++;
            Arrays.fill(tail,null);
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    private Step[] page(int index) {
        if (index==cached) return cache;
        try {
            var buffer=ByteBuffer.allocate(Math.toIntExact(offsets[index+1]-offsets[index]));
            data.position(offsets[index]);
            while (buffer.hasRemaining()) if (data.read(buffer)<=0) throw new EOFException();
            var checksum=new CRC32();
            checksum.update(buffer.array(),0,buffer.capacity()-4);
            if (buffer.getInt(buffer.capacity()-4)!=(int)checksum.getValue())
                throw new IOException("Damaged tape");
            var in=new DataInputStream(new ByteArrayInputStream(buffer.array()));
            Step[] result=new Step[PAGE];
            for (int i=0;i<PAGE;i++) {
                result[i]=new Step(in.readInt(),Kind.valueOf(in.readUTF()),in.readInt(),in.readInt(),in.readInt(),
                    Direction.valueOf(in.readUTF()),in.readDouble(),in.readDouble(),in.readDouble(),
                    in.readFloat(),in.readFloat(),Hand.valueOf(in.readUTF()),in.readUTF(),in.readUTF(),in.readBoolean(),
                    in.readDouble(),in.readDouble(),in.readDouble(),in.readInt(),in.readBoolean(),in.readBoolean(),in.readBoolean(),in.readUTF());
            }
            cache=result;
            cached=index;
            return cache;
        } catch (IOException e) { throw new UncheckedIOException(e); }
        catch (IllegalArgumentException e) { throw new UncheckedIOException(new IOException(e)); }
    }
}
