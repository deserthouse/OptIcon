package io.github.deserthouse.opticon.ui.session

import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.ui.state.FilterMode
import org.junit.Assert.assertEquals
import org.junit.Test

/** OI26-10（2027-01-01）：首页空态先分清是搜索、筛选还是应用本来就少。 */
class HomeEmptyTest {

    @Test
    fun `a keyword with no hits is a search miss when no filter is on`() {
        assertEquals(EmptyKind.SEARCH, emptyKind("zzz", FilterMode.ALL, fewVisibleApps = false))
        assertEquals(EmptyKind.SEARCH, emptyKind("  zzz ", FilterMode.ALL, fewVisibleApps = true))
    }

    @Test
    fun `a keyword under a filter keeps both reset entries`() {
        assertEquals(EmptyKind.SEARCH_AND_FILTER, emptyKind("zzz", FilterMode.MODIFIED, fewVisibleApps = false))
        assertEquals(EmptyKind.SEARCH_AND_FILTER, emptyKind("zzz", FilterMode.PICP_ADAPTED, fewVisibleApps = true))
    }

    @Test
    fun `no keyword under a filter is an empty filter, even when few apps are visible`() {
        assertEquals(EmptyKind.FILTER, emptyKind("", FilterMode.MODIFIED, fewVisibleApps = false))
        assertEquals(EmptyKind.FILTER, emptyKind("   ", FilterMode.HAS_ADAPTIVE, fewVisibleApps = true))
    }

    @Test
    fun `few visible apps is its own case, and only when nothing else explains the emptiness`() {
        assertEquals(EmptyKind.FEW_APPS, emptyKind("", FilterMode.ALL, fewVisibleApps = true))
        assertEquals(EmptyKind.NO_APPS, emptyKind("", FilterMode.ALL, fewVisibleApps = false))
    }

    @Test
    fun `each filter has its own title and All falls back to the generic one`() {
        assertEquals(R.string.empty_filter_modified_title, emptyFilterTitleRes(FilterMode.MODIFIED))
        assertEquals(R.string.empty_filter_ania_title, emptyFilterTitleRes(FilterMode.ANIA_ADAPTED))
        assertEquals(R.string.empty_filter_picp_title, emptyFilterTitleRes(FilterMode.PICP_ADAPTED))
        assertEquals(R.string.empty_filter_adaptive_title, emptyFilterTitleRes(FilterMode.HAS_ADAPTIVE))
        assertEquals(R.string.empty_no_apps_title, emptyFilterTitleRes(FilterMode.ALL))
    }
}
