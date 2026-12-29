package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.dto.AssistantDtos.ChatResponse;
import com.webvideoplayer.player.dto.AssistantDtos.ImportPlan;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.services.impl.CollectionService;
import com.webvideoplayer.player.services.impl.MovieImportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AddMovieControllerTest {

    private final MovieImportService imports = mock(MovieImportService.class);
    private final CollectionService collections = mock(CollectionService.class);
    private final AddMovieController controller = new AddMovieController(imports, collections);
    private final Collection movies = new Collection();

    @BeforeEach
    void setUp() {
        movies.setId("c1");
        when(collections.getMovieCollections()).thenReturn(List.of(movies));
    }

    private static AddMovieController.SearchRequest search(String path, String collectionId) {
        return new AddMovieController.SearchRequest(path, collectionId, null, null, null, null);
    }

    @Test
    void takesAQuotedPathAsWindowsCopiesIt() {
        ImportPlan plan = new ImportPlan("t", "Heat.mkv", "Movies", List.of());
        when(imports.prepare("D:\\Downloads\\Heat.mkv", List.of(movies), null, null, null, null, null))
                .thenReturn(new ChatResponse("", List.of(), "IMPORT_CONFIRM", null, List.of(), plan));

        assertSame(plan, controller.search(search(" \"D:\\Downloads\\Heat.mkv\" ", "c1")));
    }

    @Test
    void refusesACollectionThatIsNotAMovieCollection() {
        assertThrows(ResponseStatusException.class, () -> controller.search(search("D:\\a.mkv", "videos")));
        verifyNoInteractions(imports);
    }

    @Test
    void passesOnWhyAFilmWasNotAdded() {
        when(imports.add("t", "7")).thenReturn(new MovieImportService.Outcome(false, "Nothing was moved.", null));

        var error = assertThrows(ResponseStatusException.class,
                () -> controller.confirm(new AddMovieController.ConfirmRequest("t", "7")));

        assertEquals("Nothing was moved.", error.getReason());
    }
}
