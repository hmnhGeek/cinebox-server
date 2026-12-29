package com.webvideoplayer.player.auth;

import com.webvideoplayer.player.db.WriteTurns;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Short saves take turns, bookmarks among them; looking does not. */
class SessionFilterTurnsTest {

    @Test
    void bookmarkChangesTakeATurn() throws Exception {
        for (String[] request : new String[][]{
                {"POST", "/api/v1/media-items/abc/bookmarks"},
                {"PUT", "/api/v1/bookmarks/abc"},
                {"DELETE", "/api/v1/bookmarks/abc"}}) {
            WriteTurns turns = run(request[0], request[1]);
            verify(turns).tryTake();
            verify(turns).release();
        }
    }

    @Test
    void readingBookmarksDoesNot() throws Exception {
        verify(run("GET", "/api/v1/media-items/abc/bookmarks"), never()).tryTake();
        verify(run("GET", "/api/v1/bookmarks/abc/frame"), never()).tryTake();
    }

    private static WriteTurns run(String method, String uri) throws Exception {
        WriteTurns turns = mock(WriteTurns.class);
        when(turns.tryTake()).thenReturn(true);
        new SessionFilter(mock(AuthService.class), turns).doFilter(
                new MockHttpServletRequest(method, uri), new MockHttpServletResponse(), new MockFilterChain());
        return turns;
    }
}
