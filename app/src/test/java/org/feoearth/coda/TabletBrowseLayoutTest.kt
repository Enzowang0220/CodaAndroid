// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class TabletBrowseLayoutTest {
    @Test fun phoneCapsulesFollowSafeEdgesAndOriginalShareWithoutSqueezingCompactControls() {
        assertEquals(16.dp, landscapeSideInset(667.dp, 0.dp, 0.dp, 0.dp))
        assertEquals(52.dp, landscapeSideInset(852.dp, 46.dp, 0.dp, 21.dp))
        assertEquals(64.dp, landscapeSideInset(852.dp, 0.dp, 64.dp, 21.dp))
        assertEquals(58.dp, LandscapeBarMetrics(852.dp, 52.dp, true).cell)
        assertEquals(66.dp, LandscapeBarMetrics(946.dp, 52.dp, true).cell)
        for (width in 568..1200) {
            val margin = landscapeSideInset(width.dp, 0.dp, 0.dp, 24.dp)
            val metrics = LandscapeBarMetrics(width.dp, margin, phone = true)
            assertTrue(metrics.barWidth - metrics.cell * 7 - 36.dp >= 226.dp)
        }
    }

    @Test fun widthDrivesBothOrientationsAndSplitResizingHasHysteresis() {
        fun resolve(width: Int, previous: Boolean? = null) = BrowseLayout.resolve(width.dp, 1050.dp, true, previous)
        assertEquals(BrowseLayout.CompactTablet, resolve(759))
        assertEquals(BrowseLayout.WideTablet, resolve(760))
        assertEquals(BrowseLayout.WideTablet, resolve(744, true))
        assertEquals(BrowseLayout.CompactTablet, resolve(743, true))
        assertEquals(BrowseLayout.CompactTablet, resolve(775, false))
        assertEquals(BrowseLayout.WideTablet, resolve(776, false))
        assertEquals(BrowseLayout.WideTablet, resolve(0, true))
        assertEquals(BrowseLayout.WideTablet, BrowseLayout.resolve(1024.dp, 410.dp, true, false))
        assertEquals(BrowseLayout.CompactTablet, BrowseLayout.resolve(640.dp, 410.dp, true, true))
    }

    @Test fun foldedCoverAndLandscapePhoneKeepTheirOwnNavigation() {
        assertEquals(BrowseLayout.Phone, BrowseLayout.resolve(360.dp, 840.dp, false, true))
        assertEquals(BrowseLayout.PhoneLandscape, BrowseLayout.resolve(900.dp, 440.dp, false, true))
        assertEquals(BrowseLayout.PhoneLandscape, BrowseLayout.resolve(640.dp, 410.dp, false, null))
        assertEquals(BrowseLayout.WideTablet, BrowseLayout.resolve(840.dp, 810.dp, true, null))
    }

    @Test fun threeCapsulesFitTheSafeAreaAndStopGrowingAtTheIpadLimit() {
        for (width in 744..2000) {
            val metrics = LandscapeBarMetrics(width.dp)
            assertEquals(minOf(width - 40, 1360).dp, metrics.barWidth)
            val center = metrics.barWidth - metrics.cell * 7 - 16.dp - 20.dp
            assertTrue("center at $width", center >= 346.dp)
            assertTrue(metrics.cell in 46.dp..56.dp)
        }
        assertEquals(46.dp, LandscapeBarMetrics(760.dp).cell)
        assertEquals(53.dp, LandscapeBarMetrics(900.dp).cell)
        assertEquals(56.dp, LandscapeBarMetrics(1024.dp).cell)
        assertEquals(64.dp, LandscapeChromeMetrics.clearance)
    }

    @Test fun centerPlayerChoosesControlsByActualCapsuleWidth() {
        for (width in 300..940) {
            val metrics = TabletPlayerMetrics(width.dp)
            assertEquals(width >= 310, metrics.more)
            assertEquals(width >= 420, metrics.split)
            assertEquals(width >= 480, metrics.panelButtons)
            assertEquals(width >= 520, metrics.fullTransport)
        }
    }

    @Test fun collectionHeaderStaysInsideTheSplitPage() {
        assertEquals(280.dp, tabletDetailWidth(580.dp))
        assertEquals(312.dp, tabletDetailWidth(768.dp))
        assertEquals(328.dp, tabletDetailWidth(1024.dp))
        assertEquals(384.dp, tabletDetailWidth(1366.dp))
    }

    @Test fun wideFlowCapsAtFourHundredPointsWithoutChangingPhoneGeometry() {
        val phone = CoverFlowGeometry.forViewport(3200f, 2200f, 128f, density = 2f)
        assertEquals(800f, phone.copy(wide = true).side, .001f)
        assertEquals(2072f * .66f, phone.side, .001f)
    }

    @Test fun albumStyleDoesNotObscureArtistOrNestedDownloadPages() {
        val library = PhoneDestination(PhoneTab.Library)
        assertEquals(CoverFlowPage.Playlists, tabletCoverFlowPage(library, CatalogKind.Artists))
        val saved = library.copy(page = PhonePage.Collections)
        assertEquals(CoverFlowPage.Albums, tabletCoverFlowPage(saved, CatalogKind.Albums))
        assertNull(tabletCoverFlowPage(saved, CatalogKind.Artists))
        val album = saved.copy(collection = CatalogEntry(3, "Album", "", null, CatalogKind.Albums))
        assertEquals(CoverFlowPage.Songs(album), tabletCoverFlowPage(album, CatalogKind.Artists))
        val downloads = library.copy(page = PhonePage.Downloads)
        assertEquals(CoverFlowPage.Songs(downloads), tabletCoverFlowPage(downloads, CatalogKind.Albums))
        assertNull(tabletCoverFlowPage(downloads.copy(downloadRoute = DownloadLibraryRoute.Tasks), CatalogKind.Albums))
        assertNull(tabletCoverFlowPage(library.copy(page = PhonePage.Files), CatalogKind.Albums))
        assertTrue(coverFlowPageFor(library.copy(page = PhonePage.Files)) is CoverFlowPage.Songs)
        assertNull(tabletCoverFlowPage(PhoneDestination(PhoneTab.Home), CatalogKind.Albums))
        assertNull(tabletCoverFlowPage(PhoneDestination(PhoneTab.Explore), CatalogKind.Albums))
    }
}
