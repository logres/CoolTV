package com.gathin.tvhome;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeNoException;

public class WallpaperAgentProtocolTest {
    private static final String TOKEN="abcdef0123456789abcdef0123456789";

    @Rule public TemporaryFolder temp=new TemporaryFolder();

    private static String raw(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static WallpaperAgentProtocol.Request request(String value) throws WallpaperAgentProtocol.Invalid {
        return WallpaperAgentProtocol.decode(raw(value));
    }

    @Test public void directIconLinksAreScopedAndNeverCarryCredentials() throws Exception {
        JSONObject link=new JSONObject().put("op","subscribeIcons").put("token",TOKEN)
                .put("url","https://SITE.org:443/pixel.coolicons").put("source","oss");
        assertEquals("https://site.org/pixel.coolicons",request(link.toString()).url);
        assertThrows(WallpaperAgentProtocol.Invalid.class,()->request(link.put("secret","value").toString()));
        JSONObject stop=new JSONObject().put("op","stopIcons").put("token",TOKEN);
        assertThrows(WallpaperAgentProtocol.Invalid.class,()->request(stop.toString()));
        String scope=TOKEN+TOKEN;
        assertEquals(scope,request(stop.put("scope",scope).toString()).scope);
    }

    @Test public void ossActionsAreTypedAndRequireExplicitReplacement() throws Exception {
        JSONObject raw=new JSONObject().put("op","oss").put("token",TOKEN);
        for (String source:Arrays.asList("icons-once","icons-replace","icons-sync","icons-pause",
                "wallpapers-once","wallpapers-sync","wallpapers-pause")) {
            assertEquals(source,request(raw.put("source",source).toString()).source);
        }
        assertThrows(WallpaperAgentProtocol.Invalid.class,()->request(raw.put("source","wallpapers-replace").toString()));
        assertThrows(WallpaperAgentProtocol.Invalid.class,()->request(raw.put("source","icons-delete").toString()));
    }

    @Test public void requestFramesAreBoundedAndHaveOperationSpecificArguments() throws Exception {
        WallpaperAgentProtocol.Request list=request("{\"op\":\"list\",\"offset\":39}");
        assertEquals(39,list.offset);
        assertEquals(20,list.limit);
        assertEquals(5,request("{\"op\":\"preset\",\"number\":5}").number);
        String job="{\"op\":\"import\",\"token\":\""+TOKEN+"\"";
        assertEquals(TOKEN+TOKEN,request(job+",\"fingerprint\":\""+TOKEN+TOKEN+"\"}").fingerprint);
        assertThrows(WallpaperAgentProtocol.Invalid.class,()->request(job+"}"));
        assertThrows(WallpaperAgentProtocol.Invalid.class,()->request(job+",\"fingerprint\":\"bad\"}"));
        for (String invalid:Arrays.asList("{\"op\":\"status\",\"path\":\"/tmp/path\"}","{\"op\":\"result\"}",
                "{\"op\":\"list\",\"limit\":51}","{\"op\":\"list\",\"limit\":\"20\"}","{\"op\":\"list\",\"offset\":-1}",
                "{\"op\":\"preset\",\"number\":0}","{\"op\":\"use\",\"id\":\"shore\",\"source\":\"usb\"}",
                "{\"op\":\"refresh\",\"token\":\"../../other\"}","{\"op\":\"status\"} suffix", "{'op':'status'}",
                "{\"op\":\"status\",\"op\":\"list\"}","{\"op\":\"status\",}","{\"op\":\"status\"}"+(char)0)) {
            assertThrows(WallpaperAgentProtocol.Invalid.class,()->request(invalid));
        }
        assertThrows(WallpaperAgentProtocol.Invalid.class,()->WallpaperAgentProtocol.decode(raw("{\"op\":\"status\"}")+"="));
        assertThrows(WallpaperAgentProtocol.Invalid.class,()->WallpaperAgentProtocol.decode("_w"));
    }

    @Test public void iconChoicesSeparateWholeSetsFromIndividualApps() throws Exception {
        assertEquals("builtin",request("{\"op\":\"setIcons\",\"source\":\"builtin\"}").source);
        assertEquals("oss:墨线",request("{\"op\":\"setIcons\",\"source\":\"oss:墨线\"}").source);
        assertThrows(WallpaperAgentProtocol.Invalid.class,()->request("{\"op\":\"setIcons\",\"source\":\"builtin\",\"app\":\"com.example.tv\"}"));
        assertEquals("com.example.tv",request("{\"op\":\"icons\",\"app\":\"com.example.tv\"}").id);
        assertThrows(WallpaperAgentProtocol.Invalid.class,()->request("{\"op\":\"setIcons\",\"source\":\"follow\"}"));
        assertThrows(WallpaperAgentProtocol.Invalid.class,()->request("{\"op\":\"setIcons\",\"source\":\"mix\",\"app\":\"com.example.tv\"}"));
        assertThrows(WallpaperAgentProtocol.Invalid.class,()->request("{\"op\":\"icons\",\"app\":\"../bad\"}"));
    }

    @Test public void publicSubscriptionRequestsAreScopedAndCannotUnpairOss() throws Exception {
        String start="{\"op\":\"subscribe\",\"token\":\""+TOKEN+"\",\"url\":\"";
        assertEquals("https://site.org/download/index.json",request(start+"https://site.org/download\"}").url);
        for (String bad:Arrays.asList(start+"http://site.org\"}",start+"https://site.org/?token=abc\"}",
                "{\"op\":\"unsubscribe\",\"source\":\"oss\"}","{\"op\":\"unsubscribe\"}",
                "{\"op\":\"refresh\",\"token\":\""+TOKEN+"\",\"source\":\"local\"}",
                "{\"op\":\"use\",\"id\":\"shore\",\"scope\":\"path\"}"))
            assertThrows(WallpaperAgentProtocol.Invalid.class,()->request(bad));
        assertEquals("https",request("{\"op\":\"unsubscribe\",\"source\":\"https\"}").source);
    }

    @Test public void repliesUseUnpaddedUnicodeFrames() throws Exception {
        JSONObject expected=WallpaperAgentProtocol.object("ok",true,"message","刷新完成");
        String frame=WallpaperAgentProtocol.encode(expected);
        assertTrue(frame.matches("COOLTV1_[A-Za-z0-9_-]+"));
        String json=new String(Base64.getUrlDecoder().decode(frame.substring(WallpaperAgentProtocol.PREFIX.length())),StandardCharsets.UTF_8);
        assertEquals("刷新完成",new JSONObject(json).getString("message"));
    }

    @Test public void pagesAndSelectorsKeepCatalogIdentityWithoutExposingSourceScopeOrFiles() throws Exception {
        WallpaperFeed.Item local=item("original",true,""), cloud=item("original",false,"server-scope"),
                motion=item("motion",false,"server-scope");
        motion.preferred=true;
        motion.title="云端";
        cloud.original="private-original.png";
        List<WallpaperWorks.Work> works=WallpaperWorks.group(Arrays.asList(local,cloud,motion),Collections.emptyMap());
        JSONObject response=WallpaperAgent.page(works,1,1);
        JSONObject first=response.getJSONArray("items").getJSONObject(0);
        assertEquals(3,response.getInt("total"));
        assertEquals("shore",first.getString("id"));
        assertEquals("oss",first.getString("source"));
        assertFalse(response.toString().contains("server-scope"));
        String selector=first.getString("scope");
        assertTrue(selector.matches("[0-9a-f]{64}"));
        assertSame(motion,WallpaperAgent.target(works,request("{\"op\":\"use\",\"id\":\"shore\",\"scope\":\""+selector+"\"}")));
        assertFalse(response.toString().contains("private-original.png"));
        assertEquals(0,WallpaperAgent.page(works,10,20).getJSONArray("items").length());
        assertThrows(WallpaperAgentProtocol.Invalid.class,()->WallpaperAgent.target(works,request("{\"op\":\"use\",\"id\":\"shore\"}")));
        assertSame(motion,WallpaperAgent.target(works,request("{\"op\":\"use\",\"id\":\"shore\",\"source\":\"oss\"}")));
        assertSame(cloud,WallpaperAgent.target(works,request("{\"op\":\"use\",\"id\":\"shore\",\"source\":\"oss\",\"variant\":\"original\"}")));
    }

    @Test public void importRequiresTheExactTokenDirectoryAndARegularCatalog() throws Exception {
        File base=temp.newFolder("files");
        assertThrows(IOException.class,()->ImportNodes.agentInboxRoot(base,"../"+TOKEN));
        File root=new File(base,".cooltv-inbox/"+TOKEN+"/tv/live");
        assertTrue(root.mkdirs());
        assertThrows(ImportNodes.InboxMissing.class,()->ImportNodes.agentInboxRoot(base,TOKEN));
        File catalog=new File(root,"_catalog.v1.json");
        Files.write(catalog.toPath(),"{\"version\":1,\"works\":{}}".getBytes(StandardCharsets.UTF_8));
        assertEquals(root.getCanonicalFile(),ImportNodes.agentInboxRoot(base,TOKEN));
        assertNotNull(ImportNodes.agentInbox(base,TOKEN,base));
        assertTrue(catalog.isFile());
    }

    @Test public void anInboxSymlinkCannotRedirectToAnotherDirectory() throws Exception {
        File base=temp.newFolder("base"), outside=temp.newFolder("outside");
        File live=new File(outside,"tv/live");
        assertTrue(live.mkdirs());
        assertTrue(new File(live,"_catalog.v1.json").createNewFile());
        File parent=new File(base,".cooltv-inbox");
        assertTrue(parent.mkdir());
        File link=new File(parent,TOKEN);
        try { Files.createSymbolicLink(link.toPath(),outside.toPath()); }
        catch (IOException | UnsupportedOperationException unavailable) { assumeNoException(unavailable); }
        assertThrows(ImportNodes.InboxMissing.class,()->ImportNodes.agentInboxRoot(base,TOKEN));
    }

    private static WallpaperFeed.Item item(String variant,boolean imported,String scope) {
        return new WallpaperFeed.Item("tv/live/works/shore/"+variant+".png","\"synthetic\"",4,imported,scope);
    }
}
