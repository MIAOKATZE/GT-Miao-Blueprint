package com.miaokatze.gtmb.client.hologram;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

/** Camera readback at RenderTick.END. Compress frames on a worker and retain the original monotonic timestamps. */
final class HologramAssemblyMovie implements AutoCloseable {

    @com.github.bsideup.jabel.Desugar
    private record Sample(int[] pixels, String row, String image) {}

    private static final int WIDTH = 960, HEIGHT = 450, QUEUE = 48;
    private final IntBuffer gpu = BufferUtils.createIntBuffer(WIDTH * HEIGHT);
    private final ArrayBlockingQueue<Sample> pending = new ArrayBlockingQueue<>(QUEUE);
    private final ArrayBlockingQueue<int[]> free = new ArrayBlockingQueue<>(QUEUE);
    private final AtomicReference<Exception> failure = new AtomicReference<>();
    private final Path audio;
    private final Thread worker;
    private final Sample end = new Sample(null, null, null);
    private boolean closed;
    private int count;
    private long sequence;

    HologramAssemblyMovie(Path dir) throws IOException {
        audio = dir.resolve("openal-mix.wav");
        Files.createDirectory(dir.resolve("frames"));
        for (int i = 0; i < QUEUE; i++) free.add(new int[WIDTH * HEIGHT]);
        worker = new Thread(() -> encode(dir), "GTMB Testlab frame encoder");
        worker.setDaemon(true);
        worker.start();
    }

    void frame(Minecraft mc, String role, long now, double effectiveFov, double landmarkX, double landmarkY)
        throws IOException {
        if (closed) return;
        if (failure.get() != null) throw new IOException("Movie encoder failed", failure.get());
        if (mc.displayWidth != WIDTH || mc.displayHeight != HEIGHT) throw new IOException("Unexpected movie viewport");
        long waitStart = System.nanoTime();
        int[] pixels;
        try {
            pixels = free.poll(4, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread()
                .interrupt();
            throw new IOException("Interrupted waiting for the raw capture writer", ex);
        }
        long waitNanos = System.nanoTime() - waitStart;
        if (pixels == null) throw new IOException("Raw frame writer stalled for four seconds", failure.get());
        var view = HologramAssemblyAnimation.lastDraw();
        boolean current = view != null && view.sequence() != sequence;
        if (view != null) sequence = view.sequence();
        int framebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        try {
            if (OpenGlHelper.isFramebufferEnabled())
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, mc.getFramebuffer().framebufferObject);
            gpu.clear();
            GL11.glReadPixels(0, 0, WIDTH, HEIGHT, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, gpu);
            gpu.get(pixels);
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, framebuffer);
        }
        var name = String.format(Locale.ROOT, "%08d.bmp", count++);
        var row = now + ","
            + Files.size(audio)
            + ","
            + name
            + ","
            + role
            + ","
            + (current ? view.job() + "," + view.operation() + "," + view.motion() + "," + view.ageTicks() : ",,,")
            + ","
            + mc.thePlayer.posX
            + ","
            + mc.thePlayer.posY
            + ","
            + mc.thePlayer.posZ
            + ","
            + mc.thePlayer.rotationYaw
            + ","
            + mc.thePlayer.rotationPitch
            + ","
            + mc.gameSettings.fovSetting
            + ","
            + (current
                ? view.casingFaces() + ","
                    + view.receiverFaces()
                    + ","
                    + view.electrodes()
                    + ","
                    + view.postApplied()
                    + ","
                    + view.landedBatches()
                    + ","
                    + view.terrainReadyParts()
                    + ","
                    + view.firstPartTick()
                    + ","
                    + view.partsSealedTick()
                    + ","
                    + view.nativeReadyTick()
                    + ","
                    + view.clockReceivedTick()
                    + ","
                    + view.nativeReadyParts()
                    + ","
                    + view.pieces()
                    + ","
                    + view.drawnBatches()
                    + ","
                    + view.startTick()
                    + ","
                    + view.contactTick()
                    + ","
                    + view.maskReadyTick()
                    + ","
                    + view.heldMeshes()
                : "0,0,0,false,0,0,,,,,0,0,0,,,,-1")
            + ","
            + effectiveFov
            + ","
            + landmarkX
            + ","
            + landmarkY
            + ","
            + mc.theWorld.getTotalWorldTime()
            + ","
            + mc.theWorld.getWorldTime()
            + ","
            + mc.theWorld.getRainStrength(1)
            + ","
            + mc.gameSettings.gammaSetting
            + ","
            + waitNanos;
        pending.add(new Sample(pixels, row, name));
    }

    private void encode(Path dir) {
        var bitmap = new HologramFrameBitmap(WIDTH, HEIGHT);
        try (BufferedWriter log = Files.newBufferedWriter(dir.resolve("frames.csv"))) {
            log.write(
                "nano,wavBytes,image,role,job,operation,motion,ageTicks,x,y,z,yaw,pitch,fov,casingFaces,receiverFaces,electrodes,post,landedBatches,terrainReadyParts,firstPartTick,partsSealedTick,nativeReadyTick,clockReceivedTick,nativeReadyParts,receivedParts,drawnBatches,startTick,contactTick,maskReadyTick,heldMeshes,effectiveFov,landmarkX,landmarkY,worldTick,dayTime,rain,gamma,writerWaitNanos");
            log.newLine();
            for (Sample frame; (frame = pending.take()) != end;) {
                bitmap.write(
                    dir.resolve("frames")
                        .resolve(frame.image),
                    frame.pixels);
                log.write(frame.row);
                log.newLine();
                free.add(frame.pixels);
            }
        } catch (Exception ex) {
            failure.set(ex);
        }
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        try {
            if (worker.isAlive() && !pending.offer(end, 10, TimeUnit.SECONDS))
                throw new IllegalStateException("Movie encoder did not drain");
            worker.join(10_000);
            if (worker.isAlive() || failure.get() != null)
                throw new IllegalStateException("Movie encoder failed", failure.get());
        } catch (InterruptedException ex) {
            Thread.currentThread()
                .interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
