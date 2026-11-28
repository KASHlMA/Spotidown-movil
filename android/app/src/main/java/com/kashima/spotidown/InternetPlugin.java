package com.kashima.spotidown;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.search.SearchExtractor;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Música de internet (YouTube Music) con NewPipeExtractor: buscar canciones, las relacionadas de
 * una, y el enlace del audio para tocarla. Todo en hilos de fondo; los errores se regresan a la app.
 */
@CapacitorPlugin(name = "Internet")
public class InternetPlugin extends Plugin {
    private final ExecutorService pool = Executors.newFixedThreadPool(2);

    @Override
    public void load() {
        NewPipe.init(new NetDownloader(), new Localization("es", "MX"), new ContentCountry("MX"));
    }

    static String videoUrl(String id) { return "https://www.youtube.com/watch?v=" + id; }

    static String idOf(String url) {
        int i = url.indexOf("v=");
        if (i < 0) return url;
        String id = url.substring(i + 2);
        int amp = id.indexOf('&');
        return amp >= 0 ? id.substring(0, amp) : id;
    }

    static String biggest(List<Image> imgs) {
        String best = null;
        int bw = -1;
        for (Image im : imgs) if (im.getWidth() > bw) { bw = im.getWidth(); best = im.getUrl(); }
        return best;
    }

    static JSObject item(StreamInfoItem s) {
        JSObject o = new JSObject();
        o.put("id", idOf(s.getUrl()));
        o.put("title", s.getName());
        String artist = s.getUploaderName() == null ? "" : s.getUploaderName().replaceAll(" - Topic$", "");
        o.put("artist", artist);
        o.put("duration", s.getDuration());
        o.put("thumb", biggest(s.getThumbnails()));
        return o;
    }

    static JSObject items(List<? extends InfoItem> list, int max) {
        JSArray arr = new JSArray();
        for (InfoItem it : list) {
            if (!(it instanceof StreamInfoItem)) continue;
            arr.put(item((StreamInfoItem) it));
            if (arr.length() >= max) break;
        }
        JSObject r = new JSObject();
        r.put("items", arr);
        return r;
    }

    @PluginMethod
    public void search(PluginCall call) {
        String q = call.getString("q", "");
        pool.execute(() -> {
            try {
                SearchExtractor ex = ServiceList.YouTube.getSearchExtractor(q,
                    Collections.singletonList(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS), "");
                ex.fetchPage();
                call.resolve(items(ex.getInitialPage().getItems(), 20));
            } catch (Exception e) { call.reject(String.valueOf(e.getMessage()), e); }
        });
    }

    @PluginMethod
    public void related(PluginCall call) {
        String id = call.getString("id", "");
        pool.execute(() -> {
            try {
                StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, videoUrl(id));
                call.resolve(items(info.getRelatedItems(), 20));
            } catch (Exception e) { call.reject(String.valueOf(e.getMessage()), e); }
        });
    }

    /** El mejor audio que quepa en la calidad pedida (normal ≤ 160 kbps, ahorro ≤ 70 kbps) */
    static AudioStream pick(List<AudioStream> streams, String quality) {
        int max = "ahorro".equals(quality) ? 70 : 160;
        AudioStream best = null, low = null;
        for (AudioStream a : streams) {
            if (a.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !a.isUrl()) continue;
            int kb = a.getAverageBitrate();
            if (low == null || kb < low.getAverageBitrate()) low = a;
            if (kb <= max && (best == null || kb > best.getAverageBitrate())) best = a;
        }
        return best != null ? best : low;
    }

    @PluginMethod
    public void stream(PluginCall call) {
        String id = call.getString("id", "");
        String quality = call.getString("quality", "normal");
        pool.execute(() -> {
            try {
                StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, videoUrl(id));
                AudioStream a = pick(info.getAudioStreams(), quality);
                if (a == null) { call.reject("sin audio"); return; }
                JSObject r = new JSObject();
                r.put("url", a.getContent());
                r.put("mime", a.getFormat() != null ? a.getFormat().getMimeType() : "audio/mp4");
                r.put("bitrate", a.getAverageBitrate());
                call.resolve(r);
            } catch (Exception e) { call.reject(String.valueOf(e.getMessage()), e); }
        });
    }
}
