package com.hiking.gymsaas.device.service.impl;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.security.DevAccess;
import com.hiking.gymsaas.common.security.StoreScope;
import com.hiking.gymsaas.device.mapper.StudioMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/** 单机演示。实时帧只留最新一张，独立可解码的录像保存在静态站点之外。 */
@Service
@Profile("!bootstrap")
@RequiredArgsConstructor
public class StudioVideoService {
    private static final int MAX_CLIP = 2 * 1024 * 1024;
    private static final int MAX_FRAME = 192 * 1024;
    private static final Pattern NAME = Pattern.compile("[0-9]{13}-[a-f0-9-]{36}\\.webm");
    private final StudioMapper studio;
    private final DevAccess dev;
    @Value("${app.studio.video-dir:${user.dir}/.mono-studio-video}")
    private Path root;
    private record Frame(long time, byte[] bytes) {}
    private final Map<Path,Frame> frames = new LinkedHashMap<>();

    private Path location(long store, boolean recording) {
        long merchant = CurrentIdentity.merchantId();
        StoreScope.check(store);
        if (!dev.studio() || !studio.hasCamera(merchant,store)
                || (recording && studio.camera(merchant,store) == null)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return root.resolve(Long.toString(merchant)).resolve(Long.toString(store));
    }

    private static byte[] bounded(InputStream stream, int max) throws IOException {
        byte[] data = stream.readNBytes(max + 1);
        if (data.length > max) throw new BusinessException(ErrorCode.FILE_TOO_LARGE);
        return data;
    }

    public void receive(long store, InputStream stream, boolean frame) throws IOException {
        Path path = location(store,true);
        byte[] data = bounded(stream, frame ? MAX_FRAME : MAX_CLIP);
        if (frame) {
            if (data.length < 4 || data[0] != (byte)0xff || data[1] != (byte)0xd8
                    || data[data.length-2] != (byte)0xff || data[data.length-1] != (byte)0xd9) {
                throw new BusinessException(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
            }
            synchronized (frames) {
                frames.remove(path);
                if (frames.size() >= 64) frames.remove(frames.keySet().iterator().next());
                frames.put(path,new Frame(System.currentTimeMillis(),data));
            }
            return;
        }
        if (data.length < 32 || java.nio.ByteBuffer.wrap(data).getInt() != 0x1A45DFA3) {
            throw new BusinessException(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        }
        archive(path,data);
    }

    public byte[] latest(long store) {
        Path path = location(store,false);
        synchronized (frames) {
            frames.values().removeIf(f -> System.currentTimeMillis() - f.time() > 3000);
            var frame = frames.get(path);
            return frame == null ? null : frame.bytes();
        }
    }

    private static List<String> files(Path path) throws IOException {
        if (!Files.isDirectory(path)) return List.of();
        try (var paths = Files.list(path)) {
            return paths.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .map(p -> p.getFileName().toString()).filter(name -> NAME.matcher(name).matches())
                    .sorted(Comparator.reverseOrder()).toList();
        }
    }

    private synchronized void archive(Path path, byte[] data) throws IOException {
        Files.createDirectories(path);
        var temp = Files.createTempFile(path,"capture-", ".part");
        try {
            Files.write(temp,data);
            Files.move(temp,path.resolve(System.currentTimeMillis()+"-"+UUID.randomUUID()+".webm"),
                    StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
        long size = 0;
        int count = 0;
        for (String name : files(path)) {
            size += Files.size(path.resolve(name));
            if (++count > 120 || size > 64L * 1024 * 1024) Files.delete(path.resolve(name));
        }
    }

    public List<String> list(long store) throws IOException {
        Path path = location(store,false);
        synchronized (this) { return files(path); }
    }

    public byte[] read(long store, String name) throws IOException {
        if (!NAME.matcher(name).matches()) throw new BusinessException(ErrorCode.NOT_FOUND);
        Path path = location(store,false).resolve(name);
        synchronized (this) {
            try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                return bounded(input,MAX_CLIP);
            } catch (NoSuchFileException e) {
                throw new BusinessException(ErrorCode.NOT_FOUND);
            }
        }
    }
}
