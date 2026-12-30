package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.ai.LlmProvider;
import com.webvideoplayer.player.ai.LlmProvider.LlmMessage;
import com.webvideoplayer.player.dto.AssistantDtos.ChatRequest;
import com.webvideoplayer.player.dto.AssistantDtos.ChatResponse;
import com.webvideoplayer.player.dto.AssistantDtos.ChatTurn;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.PersonRepository;
import com.webvideoplayer.player.utils.MediaFilePathResolver;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AssistantImportRoutingTest {

    LlmProvider llm = mock(LlmProvider.class);
    MovieImportService importer = mock(MovieImportService.class);
    CollectionService collections = mock(CollectionService.class);

    SubtitleImportService subtitleImporter = mock(SubtitleImportService.class);

    AssistantService service = new AssistantService(
            llm,
            importer,
            subtitleImporter,
            mock(com.webvideoplayer.player.photos.PhotoAssistant.class),
            new com.webvideoplayer.player.auth.CurrentUser(),
            mock(MediaItemRepository.class),
            collections,
            mock(PersonRepository.class),
            mock(MediaFilePathResolver.class),
            JsonMapper.builder().build()
    );

    private void arrange() {
        Collection movies = new Collection();
        movies.setId("c1");
        movies.setTitle("Movies");
        movies.setFolder("D:\\Movies");

        when(llm.isConfigured()).thenReturn(true);
        when(collections.getAllCollections()).thenReturn(List.of(movies));
        when(llm.complete(any(), anyBoolean())).thenReturn("""
                {"action":"import","collectionName":"Movies",
                 "movieTitle":"","movieYear":null,
                 "searchTerms":[],"similarTo":[]}
                """);
        when(importer.prepare(any(), any(), any(), any(), any()))
                .thenReturn(new ChatResponse("ok", List.of()));
    }

    @org.junit.jupiter.api.BeforeEach
    void signedIn() {
        com.webvideoplayer.player.auth.SignedIn.admin();
    }

    @Test
    void pathIsHandedToImporterButNeverSentToTheModel() {
        arrange();

        String path = "D:\\My Downloads\\Some Movie (2020)\\Some Movie.mkv";

        service.chat(new ChatRequest(
                "Please move " + path + " into my Movies collection",
                List.of(), null
        ));

        verify(importer).prepare(
                eq(path), any(), eq("Movies"), eq(""), any()
        );

        ArgumentCaptor<List<LlmMessage>> sent = ArgumentCaptor.forClass(List.class);
        verify(llm).complete(sent.capture(), eq(true));

        String everything = sent.getValue().toString();
        assertFalse(everything.contains("My Downloads"), everything);
        assertFalse(everything.contains("Some Movie.mkv"), everything);
        assertTrue(everything.contains("<file>"));
    }

    @Test
    void quotedPathAndFollowUpFindThePathInHistory() {
        arrange();

        String path = "E:\\Torrents\\Film.2021.mp4";

        service.chat(new ChatRequest(
                "Movies",
                List.of(
                        new ChatTurn("user", "import \"" + path + "\""),
                        new ChatTurn("assistant", "Which collection?")
                ),
                null
        ));

        verify(importer).prepare(
                eq(path), any(), eq("Movies"), any(), any()
        );

        ArgumentCaptor<List<LlmMessage>> sent = ArgumentCaptor.forClass(List.class);
        verify(llm).complete(sent.capture(), eq(true));
        assertFalse(sent.getValue().toString().contains("Torrents"));
    }

    @Test
    void aSubtitlePathNeverReachesTheModel() {
        arrange();
        when(llm.isConfigured()).thenReturn(true);
        org.mockito.Mockito.clearInvocations(llm);

        service.chat(new com.webvideoplayer.player.dto.AssistantDtos.ChatRequest(
                "add D:\\My Subs\\Heat (1995).en.srt to Heat", java.util.List.of(), null));

        verify(subtitleImporter).prepare(eq("D:\\My Subs\\Heat (1995).en.srt"),
                org.mockito.ArgumentMatchers.argThat(words -> !words.contains("Subs") && words.contains("Heat")),
                any());
        verify(llm, org.mockito.Mockito.never()).complete(any(), anyBoolean());
    }

    @Test
    void asksForAPathWhenNoneWasGiven() {
        arrange();

        ChatResponse reply = service.chat(new ChatRequest(
                "add a movie to my collection", List.of(), null
        ));

        assertTrue(reply.reply().contains("where the movie file is"));
        assertEquals("NONE", reply.action());
    }
}
