package com.sparrowwallet.sparrow.wallet.collectibles;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The pictures under webp/ were written by libwebp (through Pillow): a 32x24 lossy picture, red on the left half and blue on the
 * right; the same with the top right quarter transparent; the same again with a colour profile and EXIF; a 9x7 lossless picture with
 * that transparency; an animation whose first frame is that picture at 8x8 and whose second is plain green; and a 600x400 lossy one.
 * The two detailed pictures (160x240: gradients, noise, shapes and thin lines, one of them fading to transparent) come with what
 * libwebp itself draws from them: the average colour of each 16x16 block, one RGBA value in hex per line.
 */
public class InscriptionWebpTest {
    private static final List<String> PICTURES = List.of("lossy", "lossy-alpha", "lossy-icc-exif", "lossless", "animated", "large", "detailed", "detailed-alpha");
    private static final int RED = 0xffc81e1e;
    private static final int BLUE = 0xff1e1ec8;

    private static byte[] picture(String name) {
        try(InputStream in = InscriptionWebpTest.class.getResourceAsStream("webp/" + name + ".webp")) {
            return in.readAllBytes();
        } catch(IOException e) {
            throw new IllegalStateException(e);
        }
    }

    //An empty RIFF file of some form: twelve bytes that say what they are and hold nothing
    private static byte[] riff(String form) {
        byte[] file = new byte[12];
        System.arraycopy("RIFF".getBytes(StandardCharsets.US_ASCII), 0, file, 0, 4);
        file[4] = 4;
        System.arraycopy(form.getBytes(StandardCharsets.US_ASCII), 0, file, 8, 4);
        return file;
    }

    private static InscriptionWebp.Pixels draw(String name) throws IOException {
        InscriptionWebp.Still still = InscriptionWebp.still(picture(name)).orElseThrow();
        return InscriptionWebp.pixels(InscriptionWebp.decode(still), 4096);
    }

    private static int at(InscriptionWebp.Pixels pixels, double x, double y) {
        return pixels.argb()[(int)(pixels.height() * y) * pixels.width() + (int)(pixels.width() * x)];
    }

    //Lossy pictures come back a few shades off, and two decoders do not round alike
    private static void assertColour(int expected, int actual) {
        for(int shift = 0; shift <= 24; shift += 8) {
            int want = (expected >> shift) & 0xff;
            int got = (actual >> shift) & 0xff;
            Assertions.assertTrue(Math.abs(want - got) <= 24, "expected " + Integer.toHexString(expected) + " but was " + Integer.toHexString(actual));
        }
    }

    private static void assertSize(int width, int height, String name) {
        Assertions.assertArrayEquals(new int[] {width, height}, InscriptionWebp.size(picture(name)).orElseThrow(), name);
    }

    @Test
    public void readsTheSizeFromTheImageData() {
        assertSize(32, 24, "lossy");
        assertSize(32, 24, "lossy-alpha");
        assertSize(32, 24, "lossy-icc-exif");
        assertSize(9, 7, "lossless");
        assertSize(8, 8, "animated");
        assertSize(600, 400, "large");
    }

    @Test
    public void drawsALossyPicture() throws IOException {
        InscriptionWebp.Pixels pixels = draw("lossy");
        Assertions.assertEquals(32, pixels.width());
        Assertions.assertEquals(24, pixels.height());
        assertColour(RED, at(pixels, 0.25, 0.25));
        assertColour(BLUE, at(pixels, 0.75, 0.25));
        assertColour(BLUE, at(pixels, 0.75, 0.75));
    }

    @Test
    public void drawsALossyPictureWithItsTransparency() throws IOException {
        InscriptionWebp.Pixels pixels = draw("lossy-alpha");
        assertColour(RED, at(pixels, 0.25, 0.25));
        Assertions.assertEquals(0, at(pixels, 0.75, 0.25) >>> 24, "the top right quarter is transparent");
        assertColour(BLUE, at(pixels, 0.75, 0.75));
    }

    @Test
    public void drawsALosslessPictureExactly() throws IOException {
        InscriptionWebp.Pixels pixels = draw("lossless");
        Assertions.assertEquals(9, pixels.width());
        Assertions.assertEquals(7, pixels.height());
        Assertions.assertEquals(RED, at(pixels, 0.25, 0.25));
        Assertions.assertEquals(0, at(pixels, 0.75, 0.25) >>> 24);
        Assertions.assertEquals(BLUE, at(pixels, 0.75, 0.75));
    }

    /** Flat test cards exercise little of a lossy decoder. These two use its prediction, its filters and its filtered transparency. */
    @Test
    public void aDetailedPictureComesOutAsLibwebpDrawsIt() throws IOException {
        for(String name : List.of("detailed", "detailed-alpha")) {
            InscriptionWebp.Pixels pixels = draw(name);
            Assertions.assertEquals(160, pixels.width());
            Assertions.assertEquals(240, pixels.height());
            List<String> expected;
            try(InputStream in = InscriptionWebpTest.class.getResourceAsStream("webp/" + name + ".blocks")) {
                expected = new String(in.readAllBytes(), StandardCharsets.US_ASCII).lines().toList();
            }
            Assertions.assertEquals(150, expected.size());
            int block = 0;
            for(int top = 0; top < 240; top += 16) {
                for(int left = 0; left < 160; left += 16) {
                    long[] sum = new long[4];
                    for(int y = top; y < top + 16; y++) {
                        for(int x = left; x < left + 16; x++) {
                            int pixel = pixels.argb()[y * 160 + x];
                            sum[0] += (pixel >> 16) & 0xff;
                            sum[1] += (pixel >> 8) & 0xff;
                            sum[2] += pixel & 0xff;
                            sum[3] += pixel >>> 24;
                        }
                    }
                    long want = Long.parseLong(expected.get(block), 16);
                    for(int channel = 0; channel < 4; channel++) {
                        long wanted = (want >> (8 * (3 - channel))) & 0xff;
                        long got = sum[channel] / 256;
                        Assertions.assertTrue(Math.abs(wanted - got) <= 6, name + " block " + block + " channel " + channel + ": expected " + wanted + " but was " + got);
                    }
                    block++;
                }
            }
        }
    }

    @Test
    public void drawsOnlyTheFirstFrameOfAnAnimation() throws IOException {
        InscriptionWebp.Pixels pixels = draw("animated");
        Assertions.assertEquals(8, pixels.width());
        Assertions.assertEquals(8, pixels.height());
        Assertions.assertEquals(RED, at(pixels, 0.25, 0.25));
        Assertions.assertEquals(BLUE, at(pixels, 0.75, 0.75));
    }

    /** A colour profile would reach the JDK's native colour library through the decoder, so the decoder never sees one. */
    @Test
    public void leavesTheColourProfileAndMetadataBehind() throws IOException {
        byte[] withProfile = picture("lossy-icc-exif");
        Assertions.assertTrue(new String(withProfile, StandardCharsets.ISO_8859_1).contains("ICCP"));

        byte[] still = InscriptionWebp.still(withProfile).orElseThrow().file();
        String text = new String(still, StandardCharsets.ISO_8859_1);
        Assertions.assertFalse(text.contains("ICCP"));
        Assertions.assertFalse(text.contains("EXIF"));
        Assertions.assertFalse(text.contains("VP8X"));
        //All that is left is the picture, byte for byte the file that never had a profile
        Assertions.assertArrayEquals(picture("lossy"), still);
        assertColour(RED, at(draw("lossy-icc-exif"), 0.25, 0.25));
    }

    @Test
    public void keepsNothingOfAnAnimationButItsFirstFrame() {
        String still = new String(InscriptionWebp.still(picture("animated")).orElseThrow().file(), StandardCharsets.ISO_8859_1);
        Assertions.assertFalse(still.contains("ANIM"));
        Assertions.assertFalse(still.contains("ANMF"));
        Assertions.assertEquals(1, still.split("VP8L", -1).length - 1);
    }

    /** The extended header's canvas is only a claim. The size that is checked and drawn is the image data's own. */
    @Test
    public void aCanvasThatDisagreesWithTheImageDataDoesNotDecide() throws IOException {
        byte[] file = picture("lossy-alpha");
        Assertions.assertEquals("VP8X", new String(file, 12, 4, StandardCharsets.ISO_8859_1));
        //Canvas width and height less one, three bytes each, after four bytes of flags: claim the largest canvas there is
        for(int i = 24; i < 30; i++) {
            file[i] = (byte)0xff;
        }
        Assertions.assertArrayEquals(new int[] {32, 24}, InscriptionWebp.size(file).orElseThrow());
        Assertions.assertTrue(InscriptionPreview.safeToDecode(file));
        InscriptionWebp.Pixels pixels = InscriptionWebp.pixels(InscriptionWebp.decode(InscriptionWebp.still(file).orElseThrow()), 4096);
        Assertions.assertEquals(32, pixels.width());
        assertColour(RED, at(pixels, 0.25, 0.25));
    }

    /** Twenty bytes can declare a picture of 16383 by 16384: it is refused before anything is decoded. */
    @Test
    public void aPictureBeyondTheLimitsIsNotDecoded() {
        byte[] file = picture("lossless");
        Assertions.assertEquals("VP8L", new String(file, 12, 4, StandardCharsets.ISO_8859_1));
        //14 bits of width less one, then 14 of height less one, after the signature byte
        file[21] = (byte)0xfe;
        file[22] = (byte)0xff;
        file[23] = (byte)0xff;
        file[24] = (byte)0x0f;
        Assertions.assertArrayEquals(new int[] {16383, 16384}, InscriptionWebp.size(file).orElseThrow());
        Assertions.assertEquals(InscriptionPreview.Kind.IMAGE, InscriptionPreview.kind("image/webp", file));
        Assertions.assertFalse(InscriptionPreview.safeToDecode(file));
        Assertions.assertThrows(IOException.class, () -> InscriptionWebp.decode(InscriptionWebp.still(file).orElseThrow()));
    }

    @Test
    public void bytesThatAreNotAWebpPictureAreNotOne() {
        Assertions.assertTrue(InscriptionWebp.size(new byte[0]).isEmpty());
        Assertions.assertTrue(InscriptionWebp.size(riff("WAVE")).isEmpty());
        Assertions.assertTrue(InscriptionWebp.size(riff("WEBP")).isEmpty());
        byte[] unknownFirstChunk = picture("lossy");
        unknownFirstChunk[15] = 'Q';
        Assertions.assertTrue(InscriptionWebp.still(unknownFirstChunk).isEmpty());
        //With no picture to draw it is shown by its type, as before
        Assertions.assertEquals(InscriptionPreview.Kind.PLACEHOLDER, InscriptionPreview.kind("image/webp", unknownFirstChunk));
        Assertions.assertEquals(InscriptionPreview.Kind.IMAGE, InscriptionPreview.kind("image/webp", picture("lossy")));
        Assertions.assertEquals(InscriptionPreview.Kind.IMAGE, InscriptionPreview.kind("text/plain", picture("lossy")), "the bytes decide, not the declared type");
        Assertions.assertTrue(InscriptionPreview.safeToDecode(picture("large")));
    }

    /**
     * Cut short at every length and with bytes changed at random, a file is refused, fails with an exception or draws some picture:
     * it never takes the thread down with an error, and never runs on (the timeout).
     */
    @Test
    @Timeout(120)
    public void brokenFilesFailCleanly() {
        Random random = new Random(20261201);
        int drawn = 0;
        int refused = 0;
        for(String name : PICTURES) {
            byte[] whole = picture(name);
            for(int length = 0; length < whole.length; length += whole.length > 400 ? 7 : 1) {
                byte[] cut = new byte[length];
                System.arraycopy(whole, 0, cut, 0, length);
                if(attempt(cut)) {
                    drawn++;
                } else {
                    refused++;
                }
            }
            for(int i = 0; i < 400; i++) {
                byte[] changed = whole.clone();
                for(int flips = 1 + random.nextInt(4); flips > 0; flips--) {
                    changed[random.nextInt(changed.length)] = (byte)random.nextInt(256);
                }
                if(attempt(changed)) {
                    drawn++;
                } else {
                    refused++;
                }
            }
        }
        Assertions.assertTrue(refused > 0 && drawn > 0, drawn + " drawn, " + refused + " refused");
    }

    //True when a picture came out. Anything other than an exception fails the test by leaving it
    private static boolean attempt(byte[] bytes) {
        Optional<InscriptionWebp.Still> still = InscriptionWebp.still(bytes);
        if(still.isEmpty() || !InscriptionPreview.safeToDecode(bytes)) {
            return false;
        }
        try {
            BufferedImage image = InscriptionWebp.decode(still.get());
            Assertions.assertEquals(still.get().width(), image.getWidth());
            Assertions.assertEquals(still.get().height(), image.getHeight());
            InscriptionWebp.pixels(image, 64);
            return true;
        } catch(IOException | RuntimeException e) {
            return false;
        }
    }

    @Test
    public void averagesALargePictureDownToTheDisplaySize() throws IOException {
        InscriptionWebp.Still still = InscriptionWebp.still(picture("large")).orElseThrow();
        InscriptionWebp.Pixels pixels = InscriptionWebp.pixels(InscriptionWebp.decode(still), 120);
        Assertions.assertEquals(120, pixels.width());
        Assertions.assertEquals(80, pixels.height());
        assertColour(RED, at(pixels, 0.25, 0.5));
        assertColour(BLUE, at(pixels, 0.75, 0.5));

        InscriptionWebp.Pixels small = InscriptionWebp.pixels(InscriptionWebp.decode(InscriptionWebp.still(picture("lossless")).orElseThrow()), 120);
        Assertions.assertEquals(9, small.width(), "a picture smaller than the display is not enlarged here");
    }

    @Test
    public void transparentPixelsDoNotColourTheirNeighboursWhenScaled() {
        BufferedImage image = new BufferedImage(4, 2, BufferedImage.TYPE_INT_ARGB);
        for(int y = 0; y < 2; y++) {
            image.setRGB(0, y, RED);
            image.setRGB(1, y, 0x0000ff00);
            image.setRGB(2, y, BLUE);
            image.setRGB(3, y, BLUE);
        }
        InscriptionWebp.Pixels pixels = InscriptionWebp.pixels(image, 2);
        Assertions.assertEquals(2, pixels.width());
        Assertions.assertEquals(1, pixels.height());
        //Half covered, and still red: the green of the invisible pixel is not mixed in
        Assertions.assertEquals(0x7fc81e1e, pixels.argb()[0]);
        Assertions.assertEquals(BLUE, pixels.argb()[1]);
    }

    @Test
    @Timeout(60)
    public void drawsOnAWorkerThread() throws Exception {
        InscriptionWebp.Pixels pixels = InscriptionWebp.draw(InscriptionWebp.still(picture("large")).orElseThrow(), 240).get(30, TimeUnit.SECONDS);
        Assertions.assertEquals(240, pixels.width());
        Assertions.assertEquals(160, pixels.height());
    }

    /**
     * A picture that is not drawn in time is given up. One that never finishes holds a worker for good, so once every worker is held
     * no more are started: the wallet shows placeholders rather than gathering stuck threads.
     */
    @Test
    @Timeout(60)
    public void aPictureThatTakesTooLongIsGivenUp() throws Exception {
        InscriptionWebp.Still still = InscriptionWebp.still(picture("lossy")).orElseThrow();
        CountDownLatch release = new CountDownLatch(1);
        InscriptionWebp.Decoder stuck = picture -> {
            try {
                release.await();
            } catch(InterruptedException e) {
                throw new IOException(e);
            }
            return InscriptionWebp.decode(picture);
        };

        try {
            for(int i = 0; i < InscriptionWebp.WORKERS; i++) {
                CompletableFuture<InscriptionWebp.Pixels> late = InscriptionWebp.draw(still, 64, 200, stuck);
                ExecutionException e = Assertions.assertThrows(ExecutionException.class, () -> late.get(30, TimeUnit.SECONDS));
                Assertions.assertInstanceOf(TimeoutException.class, e.getCause());
            }
            CompletableFuture<InscriptionWebp.Pixels> refused = InscriptionWebp.draw(still, 64);
            Assertions.assertTrue(refused.isCompletedExceptionally(), "nothing is started while every worker is held");
        } finally {
            release.countDown();
        }

        //Once the held workers come back, pictures are drawn again
        InscriptionWebp.Pixels pixels = null;
        for(int i = 0; i < 100 && pixels == null; i++) {
            try {
                pixels = InscriptionWebp.draw(still, 64).get(30, TimeUnit.SECONDS);
            } catch(ExecutionException e) {
                Thread.sleep(50);
            }
        }
        Assertions.assertNotNull(pixels);
    }

    @Test
    public void imageIoIsNotOfferedTheWebpReader() throws IOException {
        InscriptionWebp.keepOutOfImageIo();
        Assertions.assertFalse(ImageIO.getImageReadersByFormatName("webp").hasNext());
        Assertions.assertNull(ImageIO.read(new ByteArrayInputStream(picture("lossy"))));
    }
}
