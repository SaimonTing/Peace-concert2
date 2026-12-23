package com.peace.concert;

import javazoom.jl.decoder.Bitstream;
import javazoom.jl.decoder.Decoder;
import javazoom.jl.decoder.Header;
import javazoom.jl.decoder.SampleBuffer;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.ShortBuffer;
import java.nio.file.*;

public final class Audio {

    /** MP3 -> 48kHz mono, pure Java decoder (JLayer), native library lage na */
    public static short[] load(Path file) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream mono = new DataOutputStream(bytes);
        int rate = 0;
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
            Bitstream stream = new Bitstream(in);
            Decoder decoder = new Decoder();
            for (Header header; (header = stream.readFrame()) != null; stream.closeFrame()) {
                SampleBuffer buffer = (SampleBuffer) decoder.decodeFrame(header, stream);
                int channels = buffer.getChannelCount();
                rate = buffer.getSampleFrequency();
                short[] data = buffer.getBuffer();
                for (int i = 0; i + channels <= buffer.getBufferLength(); i += channels) {
                    int sum = 0;
                    for (int c = 0; c < channels; c++) sum += data[i + c];
                    mono.writeShort(sum / channels);
                }
                if (bytes.size() > 48000 * 2 * 60 * 20) throw new IOException("Gaan 20 minute er beshi");
            }
        }
        if (rate == 0) throw new IOException("Eta valid MP3 file na");
        ShortBuffer source = ByteBuffer.wrap(bytes.toByteArray()).asShortBuffer();
        int frames = source.limit();
        double ratio = rate / 48000.0;
        short[] out = new short[(int) (frames / ratio)];
        for (int i = 0; i < out.length; i++) {
            double pos = i * ratio;
            int a = (int) pos;
            int b = Math.min(a + 1, frames - 1);
            out[i] = (short) (source.get(a) + (source.get(b) - source.get(a)) * (pos - a));
        }
        return out;
    }

    /** Direct link theke download. Server er private network e request jete dey na. */
    public static void download(String url, Path target, long maxBytes) throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(java.time.Duration.ofSeconds(15))
                .build();
        URI uri = URI.create(url);
        for (int hop = 0; hop < 5; hop++) {
            String scheme = uri.getScheme();
            if (!"http".equals(scheme) && !"https".equals(scheme)) throw new IOException("Shudhu http/https link");
            for (InetAddress a : InetAddress.getAllByName(uri.getHost())) {
                if (a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress() || a.isAnyLocalAddress())
                    throw new IOException("Private address allow kora hoy na");
            }
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(java.time.Duration.ofSeconds(60))
                    .header("User-Agent", "PeaceConcert/0.1").build();
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = response.body()) {
                int code = response.statusCode();
                if (code >= 300 && code < 400) {
                    uri = uri.resolve(response.headers().firstValue("location").orElseThrow());
                    continue;
                }
                if (code != 200) throw new IOException("HTTP " + code);
                Path temp = Files.createTempFile(target.getParent(), "dl", ".part");
                try {
                    try (OutputStream out = Files.newOutputStream(temp)) {
                        byte[] buffer = new byte[8192];
                        long total = 0;
                        for (int n; (n = in.read(buffer)) != -1; ) {
                            total += n;
                            if (total > maxBytes) throw new IOException("File onek boro");
                            out.write(buffer, 0, n);
                        }
                    }
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(temp);
                }
                return;
            }
        }
        throw new IOException("Onek beshi redirect");
    }
}
