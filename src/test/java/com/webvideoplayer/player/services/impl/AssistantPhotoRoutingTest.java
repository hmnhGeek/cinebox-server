package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.ai.LlmProvider;
import com.webvideoplayer.player.ai.LlmProvider.LlmMessage;
import com.webvideoplayer.player.dto.AssistantDtos.ChatRequest;
import com.webvideoplayer.player.dto.AssistantDtos.ChatResponse;
import com.webvideoplayer.player.dto.AssistantDtos.PhotoCard;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.photos.PhotoAsk;
import com.webvideoplayer.player.photos.PhotoAssistant;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.PersonRepository;
import com.webvideoplayer.player.utils.MediaFilePathResolver;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AssistantPhotoRoutingTest {

    LlmProvider llm = mock(LlmProvider.class);
    PhotoAssistant photos = mock(PhotoAssistant.class);
    CollectionService collections = mock(CollectionService.class);
    MediaItemRepository media = mock(MediaItemRepository.class);

    AssistantService service = new AssistantService(
            llm,
            mock(MovieImportService.class),
            mock(SubtitleImportService.class),
            photos,
            new com.webvideoplayer.player.auth.CurrentUser(),
            media,
            collections,
            mock(PersonRepository.class),
            mock(MediaFilePathResolver.class),
            JsonMapper.builder().build()
    );

    @org.junit.jupiter.api.BeforeEach
    void signedIn() {
        com.webvideoplayer.player.auth.SignedIn.admin();
    }

    @Test
    @SuppressWarnings("unchecked")
    void theModelsReadingGoesToThePhotoAssistantAndNothingElseIsSent() {
        Collection movies = new Collection();
        movies.setId("c1");
        movies.setTitle("Movies");
        movies.setFolder("D:\\Movies");
        when(llm.isConfigured()).thenReturn(true);
        when(collections.getMovieCollections()).thenReturn(List.of(movies));
        when(llm.complete(any(), anyBoolean())).thenReturn("""
                {"action":"photos","photo":{"terms":["goa"],"slideshow":true,"surprise":"yes",
                 "music":"golden-hour","seconds":8,"reply":"Back to the coast."}}
                """);
        when(photos.answer(any())).thenReturn(ChatResponse.photos("ok", List.of(), null));

        service.chat(new ChatRequest("Goa pictures, slowly", List.of(), null));

        verify(photos).answer(new PhotoAsk(
                List.of("goa"), true, false, false, "golden-hour", 8, "Back to the coast."));
        ArgumentCaptor<List<LlmMessage>> sent = ArgumentCaptor.forClass(List.class);
        verify(llm, times(1)).complete(sent.capture(), anyBoolean());
        assertFalse(sent.getValue().toString().contains("D:\\Movies"));
    }

    @Test
    void aMovieRequestNeverReachesThePhotoAssistant() {
        when(llm.isConfigured()).thenReturn(true);
        when(collections.getMovieCollections()).thenReturn(List.of());
        when(llm.complete(any(), anyBoolean()))
                .thenReturn("{\"action\":\"search\",\"searchTerms\":[\"comedy\"],\"photo\":{\"terms\":[\"x\"]}}");

        service.chat(new ChatRequest("a comedy", List.of(), null));

        verify(photos, never()).answer(any());
    }

    private ChatResponse ask(String message, String plan) {
        Collection movies = new Collection();
        movies.setId("c1");
        movies.setTitle("Movies");
        when(llm.isConfigured()).thenReturn(true);
        when(collections.getMovieCollections()).thenReturn(List.of(movies));
        when(llm.complete(any(), anyBoolean())).thenReturn(plan);
        when(media.searchVideos(any(), any(), any())).thenReturn(org.springframework.data.domain.Page.empty());
        return service.chat(new ChatRequest(message, List.of(), null));
    }

    private final PhotoCard goa = new PhotoCard("ALBUM", "Goa", "3 photos", "p1", "Goa", null, true);

    @Test
    void withoutTheWordsBothAreSearchedWhateverTheModelThought() {
        when(photos.alsoMatching(List.of("goa"))).thenReturn(List.of(goa));

        for (String action : List.of("search", "photos", "chat")) {
            ChatResponse response = ask("our trip to Goa", "{\"action\":\"" + action + "\",\"names\":[\"Goa\"]}");
            assertEquals(List.of(goa), response.photos(), action);
            assertNull(response.slideshow(), "nothing starts by itself");
        }
        verify(media, times(3)).searchVideos(any(), any(), any());
        verify(photos, never()).answer(any());
    }

    @Test
    void sayingMoviesKeepsPhotosOut() {
        ask("Goa movies", "{\"action\":\"search\",\"names\":[\"Goa\"],\"searchTerms\":[\"goa\"]}");
        ask("videos from Goa", "{\"action\":\"photos\",\"names\":[\"Goa\"]}");

        verify(photos, never()).alsoMatching(any());
        verify(photos, never()).answer(any());
    }

    @Test
    void aMissingOrFailingPhotoLookupKeepsTheMovieAnswer() {
        String plan = "{\"action\":\"search\",\"names\":[\"Goa\"],\"searchTerms\":[\"goa\"]}";
        when(photos.alsoMatching(List.of("goa"))).thenReturn(List.of()).thenThrow(new IllegalStateException());

        assertEquals("NONE", ask("Goa", plan).action());
        assertTrue(ask("Goa", plan).photos().isEmpty());
    }
}
