package com.sparrowwallet.sparrow.wallet.collectibles;

import com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi;

import javax.imageio.ImageReader;
import javax.imageio.spi.IIORegistry;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Draws a WebP picture from bytes nobody vouches for: an inscription is whatever its maker put on the chain.
 *
 * The decoder is written in Java, so bytes made to break it end in an exception or a wrong picture and no further: there is no memory
 * for them to reach beyond the decoder's own arrays, and it opens no file and no connection. To keep it that way the file is first cut
 * down to the still picture, the first frame's image data and its transparency, written out again as a new plain file. A colour
 * profile, EXIF, XMP and anything unknown are left behind: the decoder would hand a colour profile to the JDK's colour library, which is
 * native code. The picture's size is read from the image data itself, held to the limits of the other formats before anything is
 * decoded, and compared with what the decoder reads. Decoding runs on its own threads, with a time limit, never on the UI thread.
 */
final class InscriptionWebp {
    static final int WORKERS = 2;
    static final long LIMIT_MILLIS = 5000;
    private static final int QUEUED = 256;
    private static final int MAX_CHUNKS = 4096;

    private static final String LOSSY = "VP8 ";
    private static final String LOSSLESS = "VP8L";
    private static final String EXTENDED = "VP8X";
    private static final String ALPHA = "ALPH";
    private static final String FRAME = "ANMF";
    private static final int FRAME_HEADER = 16;
    private static final int EXTENDED_HEADER = 10;
    private static final int ANIMATION_FLAG = 0x02;
    private static final int ALPHA_FLAG = 0x10;

    //Pictures given up at the time limit whose decoding has still not returned. With every worker held by one, no more are started
    private static final AtomicInteger overdue = new AtomicInteger();
    private static final ThreadPoolExecutor decoders = new ThreadPoolExecutor(WORKERS, WORKERS, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(QUEUED), daemon("webp-preview"));
    private static final ScheduledExecutorService limits = Executors.newSingleThreadScheduledExecutor(daemon("webp-preview-limit"));

    static {
        decoders.allowCoreThreadTimeOut(true);
        keepOutOfImageIo();
    }

    /** The still picture of a WebP file as a plain file of its own, with the size its image data declares. */
    record Still(byte[] file, int width, int height) {}

    /** A picture as rows of ARGB pixels, alpha not multiplied in. */
    record Pixels(int width, int height, int[] argb) {}

    interface Decoder {
        BufferedImage decode(Still still) throws IOException;
    }

    private record Chunk(String type, int start, int length) {}

    private record Picture(Chunk image, Chunk alpha, int width, int height) {}

    private InscriptionWebp() {
    }

    static boolean isWebp(byte[] b) {
        return b != null && b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P';
    }

    /** Width and height declared by the image data of the first frame, if these bytes are a WebP file with one. */
    static Optional<int[]> size(byte[] bytes) {
        return picture(bytes).map(picture -> new int[] {picture.width(), picture.height()});
    }

    /** The first frame's image data and transparency, re-wrapped as a plain WebP file that holds nothing else. */
    static Optional<Still> still(byte[] bytes) {
        Optional<Picture> found = picture(bytes);
        if(found.isEmpty()) {
            return Optional.empty();
        }
        Picture picture = found.get();
        ByteArrayOutputStream chunks = new ByteArrayOutputStream(picture.image().length() + 64);
        //Lossless image data carries its own transparency; only lossy data needs the extended layout to have any
        if(picture.alpha() != null && picture.image().type().equals(LOSSY)) {
            byte[] header = new byte[EXTENDED_HEADER];
            header[0] = ALPHA_FLAG;
            put24(header, 4, picture.width() - 1);
            put24(header, 7, picture.height() - 1);
            write(chunks, EXTENDED, header, 0, header.length);
            write(chunks, ALPHA, bytes, picture.alpha().start(), picture.alpha().length());
        }
        write(chunks, picture.image().type(), bytes, picture.image().start(), picture.image().length());

        ByteArrayOutputStream file = new ByteArrayOutputStream(chunks.size() + 12);
        file.writeBytes("RIFF".getBytes(StandardCharsets.US_ASCII));
        put32(file, chunks.size() + 4);
        file.writeBytes("WEBP".getBytes(StandardCharsets.US_ASCII));
        file.writeBytes(chunks.toByteArray());
        return Optional.of(new Still(file.toByteArray(), picture.width(), picture.height()));
    }

    private static Optional<Picture> picture(byte[] bytes) {
        if(!isWebp(bytes)) {
            return Optional.empty();
        }
        int end = (int)Math.min(bytes.length, 8 + u32(bytes, 4));
        List<Chunk> file = chunks(bytes, 12, end);
        if(file.isEmpty()) {
            return Optional.empty();
        }

        Chunk first = file.getFirst();
        List<Chunk> within;
        if(first.type().equals(LOSSY) || first.type().equals(LOSSLESS)) {
            within = List.of(first);
        } else if(first.type().equals(EXTENDED) && first.length() == EXTENDED_HEADER) {
            if((bytes[first.start()] & ANIMATION_FLAG) != 0) {
                Chunk frame = file.stream().filter(chunk -> chunk.type().equals(FRAME)).findFirst().orElse(null);
                if(frame == null || frame.length() < FRAME_HEADER) {
                    return Optional.empty();
                }
                within = chunks(bytes, frame.start() + FRAME_HEADER, frame.start() + frame.length());
            } else {
                within = file.subList(1, file.size());
            }
        } else {
            return Optional.empty();
        }

        Chunk alpha = null;
        for(Chunk chunk : within) {
            if(chunk.type().equals(ALPHA) && alpha == null) {
                alpha = chunk;
            } else if(chunk.type().equals(LOSSY) || chunk.type().equals(LOSSLESS)) {
                int[] size = chunk.type().equals(LOSSY) ? lossySize(bytes, chunk) : losslessSize(bytes, chunk);
                return size == null ? Optional.empty() : Optional.of(new Picture(chunk, alpha, size[0], size[1]));
            }
        }
        return Optional.empty();
    }

    //The chunks laid end to end between two offsets. One that claims more bytes than there are ends the list
    private static List<Chunk> chunks(byte[] bytes, int from, int to) {
        List<Chunk> chunks = new ArrayList<>();
        int pos = from;
        while(pos >= from && pos <= to - 8 && chunks.size() < MAX_CHUNKS) {
            long length = u32(bytes, pos + 4);
            int start = pos + 8;
            if(length > to - start) {
                break;
            }
            chunks.add(new Chunk(new String(bytes, pos, 4, StandardCharsets.ISO_8859_1), start, (int)length));
            pos = start + (int)length + ((int)length & 1);
        }
        return chunks;
    }

    //A VP8 key frame: three bytes of frame tag, the start code 9d 01 2a, then 14 bits each of width and height
    private static int[] lossySize(byte[] bytes, Chunk chunk) {
        int p = chunk.start();
        if(chunk.length() < 10 || (bytes[p] & 1) != 0 || (bytes[p + 3] & 0xff) != 0x9d || bytes[p + 4] != 0x01 || bytes[p + 5] != 0x2a) {
            return null;
        }
        int width = ((bytes[p + 6] & 0xff) | (bytes[p + 7] & 0xff) << 8) & 0x3fff;
        int height = ((bytes[p + 8] & 0xff) | (bytes[p + 9] & 0xff) << 8) & 0x3fff;
        return width > 0 && height > 0 ? new int[] {width, height} : null;
    }

    //VP8L: the signature 2f, then 14 bits each of width and height less one, a transparency bit and three bits of version
    private static int[] losslessSize(byte[] bytes, Chunk chunk) {
        int p = chunk.start();
        if(chunk.length() < 5 || bytes[p] != 0x2f) {
            return null;
        }
        long bits = u32(bytes, p + 1);
        if((bits >>> 29) != 0) {
            return null;
        }
        return new int[] {(int)(bits & 0x3fff) + 1, (int)((bits >>> 14) & 0x3fff) + 1};
    }

    /** The still picture, decoded. Refuses one beyond the preview limits, and one whose size the decoder reads differently. */
    static BufferedImage decode(Still still) throws IOException {
        if(!InscriptionPreview.withinLimits(still.width(), still.height(), 1)) {
            throw new IOException("WebP picture is larger than the preview limits");
        }
        //Made here, never looked up: ImageIO does not get to choose a reader for these bytes
        ImageReader reader = new WebPImageReaderSpi().createReaderInstance(null);
        try(ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(still.file()))) {
            reader.setInput(input, false, true);
            if(reader.getWidth(0) != still.width() || reader.getHeight(0) != still.height()) {
                throw new IOException("WebP picture declares two different sizes");
            }
            return reader.read(0, null);
        } finally {
            reader.dispose();
        }
    }

    /** The picture's pixels, averaged down to fit within maxSide. A smaller picture is kept as it is. */
    static Pixels pixels(BufferedImage image, int maxSide) {
        int width = image.getWidth();
        int height = image.getHeight();
        if(width <= maxSide && height <= maxSide) {
            return new Pixels(width, height, image.getRGB(0, 0, width, height, null, 0, width));
        }

        double scale = Math.min((double)maxSide / width, (double)maxSide / height);
        int toWidth = Math.max(1, (int)Math.round(width * scale));
        int toHeight = Math.max(1, (int)Math.round(height * scale));
        int[] argb = new int[toWidth * toHeight];
        int[] row = new int[width];
        //Colour is weighted by alpha, so a transparent pixel's colour does not bleed into its neighbours
        long[] alpha = new long[toWidth];
        long[] red = new long[toWidth];
        long[] green = new long[toWidth];
        long[] blue = new long[toWidth];
        int[] count = new int[toWidth];
        int toY = 0;
        for(int y = 0; y < height; y++) {
            image.getRGB(0, y, width, 1, row, 0, width);
            for(int x = 0; x < width; x++) {
                int toX = (int)((long)x * toWidth / width);
                int pixel = row[x];
                int a = pixel >>> 24;
                alpha[toX] += a;
                red[toX] += (long)((pixel >> 16) & 0xff) * a;
                green[toX] += (long)((pixel >> 8) & 0xff) * a;
                blue[toX] += (long)(pixel & 0xff) * a;
                count[toX]++;
            }
            int nextY = (int)((long)(y + 1) * toHeight / height);
            if(nextY != toY) {
                for(int toX = 0; toX < toWidth; toX++) {
                    long a = alpha[toX];
                    int outAlpha = count[toX] == 0 ? 0 : (int)(a / count[toX]);
                    int outRed = a == 0 ? 0 : (int)(red[toX] / a);
                    int outGreen = a == 0 ? 0 : (int)(green[toX] / a);
                    int outBlue = a == 0 ? 0 : (int)(blue[toX] / a);
                    argb[toY * toWidth + toX] = outAlpha << 24 | outRed << 16 | outGreen << 8 | outBlue;
                    alpha[toX] = red[toX] = green[toX] = blue[toX] = 0;
                    count[toX] = 0;
                }
                toY = nextY;
            }
        }
        return new Pixels(toWidth, toHeight, argb);
    }

    /** Decodes and scales the picture on a worker thread. The result fails instead when the picture cannot be drawn in time. */
    static CompletableFuture<Pixels> draw(Still still, int maxSide) {
        return draw(still, maxSide, LIMIT_MILLIS, InscriptionWebp::decode);
    }

    static CompletableFuture<Pixels> draw(Still still, int maxSide, long limitMillis, Decoder decoder) {
        CompletableFuture<Pixels> result = new CompletableFuture<>();
        if(overdue.get() >= WORKERS) {
            result.completeExceptionally(new IOException("WebP pictures that did not finish hold every worker"));
            return result;
        }

        try {
            decoders.execute(() -> {
                //finished, late: whichever of the worker and the time limit comes second sees what the first did
                boolean[] state = new boolean[2];
                ScheduledFuture<?> limit = limits.schedule(() -> {
                    synchronized(state) {
                        if(!state[0]) {
                            state[1] = true;
                            overdue.incrementAndGet();
                            result.completeExceptionally(new TimeoutException("WebP picture took too long to draw"));
                        }
                    }
                }, limitMillis, TimeUnit.MILLISECONDS);
                try {
                    result.complete(pixels(decoder.decode(still), maxSide));
                } catch(Throwable t) {
                    //Out of memory and stack overflow included: the picture is given up, the app carries on
                    result.completeExceptionally(t);
                } finally {
                    limit.cancel(false);
                    synchronized(state) {
                        state[0] = true;
                        if(state[1]) {
                            overdue.decrementAndGet();
                        }
                    }
                }
            });
        } catch(RejectedExecutionException e) {
            result.completeExceptionally(e);
        }
        return result;
    }

    /**
     * Takes the decoder's library out of ImageIO's registry, where its jars announce themselves. Nothing in the app asks ImageIO for a
     * WebP reader, and after this ImageIO cannot pick one for a file read elsewhere: the only way to this decoder is {@link #decode}.
     */
    static void keepOutOfImageIo() {
        IIORegistry registry = IIORegistry.getDefaultInstance();
        List<Object> providers = new ArrayList<>();
        registry.getCategories().forEachRemaining(category -> registry.getServiceProviders(category, false).forEachRemaining(provider -> {
            if(provider.getClass().getName().startsWith("com.twelvemonkeys.")) {
                providers.add(provider);
            }
        }));
        providers.forEach(registry::deregisterServiceProvider);
    }

    private static ThreadFactory daemon(String name) {
        return runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        };
    }

    private static long u32(byte[] bytes, int pos) {
        return (bytes[pos] & 0xffL) | (bytes[pos + 1] & 0xffL) << 8 | (bytes[pos + 2] & 0xffL) << 16 | (bytes[pos + 3] & 0xffL) << 24;
    }

    private static void put24(byte[] bytes, int pos, int value) {
        bytes[pos] = (byte)value;
        bytes[pos + 1] = (byte)(value >> 8);
        bytes[pos + 2] = (byte)(value >> 16);
    }

    private static void put32(ByteArrayOutputStream out, int value) {
        out.write(value);
        out.write(value >> 8);
        out.write(value >> 16);
        out.write(value >> 24);
    }

    private static void write(ByteArrayOutputStream out, String type, byte[] bytes, int start, int length) {
        out.writeBytes(type.getBytes(StandardCharsets.ISO_8859_1));
        put32(out, length);
        out.write(bytes, start, length);
        if((length & 1) != 0) {
            out.write(0);
        }
    }
}
