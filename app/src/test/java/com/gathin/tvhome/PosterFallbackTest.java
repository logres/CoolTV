package com.gathin.tvhome;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public final class PosterFallbackTest {
    @Test public void extractsAFlatBackedGlyphWithoutTintingBackground() {
        int[] icon=new int[32*32];Arrays.fill(icon,0xffffffff);
        for(int i=4;i<28;i++) for(int j=4;j<28;j++)
            if(Math.abs(i-j)<4 || Math.abs(i+j-31)<4)icon[32*i+j]=0xff1266ee;
        int[] mask=PosterGlyph.silhouette(icon,32,false);
        assertNotNull(mask);
        assertEquals(255,mask[32*16+16]>>>24);
        assertEquals(0,mask[32*4+14]>>>24);
        assertEquals(0xffffffff,icon[0]);
    }

    @Test public void multicolouredBordersAndFlatBlobsKeepTheirOriginalIcon() {
        int[] icon=new int[32*32];
        for(int i=0;i<icon.length;i++)icon[i]=(i%2==0)?0xfffd4761:0xff2460f1;
        assertNull(PosterGlyph.silhouette(icon,32,false));
        Arrays.fill(icon,0xff1144ff);
        assertNull(PosterGlyph.silhouette(icon,32,false));
        assertNull(PosterGlyph.silhouette(new int[2],32,true));
    }

    @Test public void onlyStaticFilesCanUsePaper() {
        int[] image=new int[80*45];Arrays.fill(image,0xffffffff);
        for(int i=15;i<35;i++)for(int j=30;j<60;j++)image[i*80+j]=0xffd61b55;
        WallpaperDesign still=PosterSample.recommend(image,false);
        assertEquals("paper",still.fit);
        assertEquals("#161C2C",still.foreground);
        assertEquals("#D61B55",still.accent);
        assertEquals(0,still.shade);
        assertEquals("cover",PosterSample.recommend(image,true).fit);
    }

    @Test public void unindexedFilesPreferAQuietSideAndAvoidBusyCorners() {
        for(int side=0;side<2;side++) {
            int[] image=new int[80*45];Arrays.fill(image,0xff182024);
            for(int y=0;y<45;y++)for(int x=0;x<80;x++) {
                if((x<40)==(side==0) && (x+y)%2==0)image[y*80+x]=0xffffffff;
            }
            WallpaperDesign d=PosterSample.recommend(image,false);
            assertEquals(side==0?"right":"left",d.layout);
            assertEquals("#FFFFFF",d.foreground);
            assertEquals("auto",d.mode);
        }
        assertNull(PosterSample.recommend(null,false));
    }

    @Test public void denseSidesCanUseAQuietLowerBand() {
        int[] image=new int[80*45];Arrays.fill(image,0xff151633);
        for(int i=0;i<80*36;i+=2)image[i]=0xffdefaae;
        assertTrue(PosterSample.recommend(image,true).layout.startsWith("bottom-"));
    }
}
