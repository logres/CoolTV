package com.gathin.tvhome;

import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import static org.junit.Assert.*;

public class SourceAccessTest {
    @Test public void credentialsRequireAnOfficialBucketAndUseThePairingFormat() throws Exception {
        String host="demo-bucket.oss-cn-hangzhou.aliyuncs.com";
        OssEndpoint endpoint=OssEndpoint.parse("https://"+host+"/tv/live/_icons.v1.json");
        assertEquals(OssEndpoint.parse(host).bucket,endpoint.bucket);
        String id="DEMO0000000000", secret="fixture_only_000000";
        assertEquals("TVOSS1\ndemo-bucket\ncn-hangzhou\n"+id+"\n"+secret,
                new String(endpoint.payload(id.toCharArray(),secret.toCharArray()),StandardCharsets.US_ASCII));
        for (String bad:new String[]{"http://"+host,"https://a@"+host,host+".example.org",
                host+"/../other",host+"/custom/",host+":444",host+"?key=x",host+"#fragment","site.org"})
            assertThrows(WallpaperFeed.Failure.class,()->OssEndpoint.parse(bad));
        assertThrows(WallpaperFeed.Failure.class,()->endpoint.payload(id.toCharArray(),"x".toCharArray()));
    }

    @Test public void subscriptionsAreDistinctAndMissingGlyphsUseAppArt() throws Exception {
        HttpsIconFeeds.Feed feed=new HttpsIconFeeds.Feed("https://SITE.org:443/pixel.coolicons",false);
        assertEquals("https://site.org/pixel.coolicons",feed.url);
        assertEquals("pixel",feed.name());
        assertTrue(IconLibrary.web(feed.id));
        assertFalse(IconLibrary.remote(feed.id));
        assertEquals(feed.id,IconPlan.read(feed.id,"builtin").resolve(true,true));
        assertEquals("original",IconPlan.read(feed.id,"builtin").resolve(false,true));
        assertTrue(new HttpsIconFeeds.Feed("https://gallery.oss-cn-hangzhou.aliyuncs.com/_icons.v1.json",false).oss);
        for (String bad:new String[]{"http://site.org/icons.json","https://site.org/folder/","https://site.org/icons.json?key=x"})
            assertThrows(WallpaperFeed.Failure.class,()->HttpsWallpaperSource.address(bad,true));
        assertTrue(HttpsIconFeeds.safeTag("W/\"abcdef1234\""));
        assertFalse(HttpsIconFeeds.safeTag("\"x\"\r\nX: y"));
    }

    @Test public void shippedAndSampleArtworkRemainIndependent() throws Exception {
        CloudIconCatalog builtin=CloudIconCatalog.parse(Files.readAllBytes(Paths.get("src/main/assets/app-icons.v1.json")));
        CloudIconCatalog pixel=CloudIconCatalog.parse(Files.readAllBytes(Paths.get("../examples/pixel/_icons.v1.json")));
        assertEquals(15,builtin.enabled.size());
        assertEquals(10,pixel.enabled.size());
        assertTrue(builtin.enabled.keySet().containsAll(pixel.enabled.keySet()));
        for (String key:pixel.enabled.keySet())
            assertTrue(pixel.enabled.get(key).get(0).segments.size()>builtin.enabled.get(key).get(0).segments.size());
    }
}
