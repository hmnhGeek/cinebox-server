package com.webvideoplayer.player.auth;

import com.webvideoplayer.player.ai.LlmProvider;
import com.webvideoplayer.player.entities.*;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.repositories.*;
import com.webvideoplayer.player.services.impl.MediaCatalogSyncService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

/**
 * Runs the real server on a throwaway database, sets it up, and asks it for things as an
 * administrator, as a member, and as nobody.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AccessTest {

    private static final Path DIR;
    private static final String PASSWORD = "a long test password";
    /** In the name of everything the member was not given. */
    private static final String SECRET = "Zulusecret";

    static {
        try {
            DIR = Files.createTempDirectory("cinebox-access-test");
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("cinebox.database.path", () -> DIR.resolve("test.db").toString());
        r.add("cinebox.database.key-file", () -> DIR.resolve("db.key").toString());
        r.add("cinebox.person-profiles.storage.root", () -> DIR.resolve("profiles").toString());
        r.add("cinebox.person-profiles.storage.key-file", () -> DIR.resolve("img.key").toString());
    }

    @Value("${local.server.port}")
    int port;

    @Autowired CollectionRepository collections;
    @Autowired WishlistEntryRepository wishes;
    @Autowired PhotoCollectionRepository photoCollections;
    @Autowired MediaItemRepository items;
    @Autowired MediaMetadataRepository metadata;
    @Autowired GenreRepository genres;
    @Autowired StudioRepository studios;
    @Autowired TagRepository tags;
    @Autowired MediaItemTagRepository itemTags;
    @Autowired PersonRepository people;
    @Autowired MediaItemPersonRepository roles;
    @Autowired PlaybackProgressRepository oldProgress;
    @Autowired TransactionTemplate transaction;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;

    /** Stands in for the AI service, so what would be sent to it can be read. */
    @MockitoBean LlmProvider llm;
    @Autowired PasswordReset passwordReset;
    @Autowired MediaCatalogSyncService catalog;
    @Autowired UserRepository accounts;
    @Autowired UserAdminService userAdmin;

    private final HttpClient http = HttpClient.newHttpClient();

    /** The ids of one side: what a member was given, or what they were not. */
    private record Side(String collection, String photos, String item, String person, String genre,
                        String studio, String tag) {
    }

    private Side shown;
    private Side hidden;
    private String admin;
    private String member;
    private String memberId;

    @BeforeAll
    void library() throws Exception {
        shown = side("Alpha");
        hidden = side(SECRET);
        // Saved before there were accounts.
        transaction.executeWithoutResult(status -> {
            PlaybackProgress before = new PlaybackProgress();
            before.setMediaItem(items.findById(shown.item()).orElseThrow());
            before.setPositionSeconds(600L);
            before.setDurationSeconds(6000L);
            before.setProgressPercent(10.0);
            oldProgress.save(before);
        });
    }

    private Side side(String name) throws IOException {
        Path movies = Files.createDirectories(DIR.resolve(name + "-movies"));
        Path film = Files.createDirectories(movies.resolve(name + " Film"));
        Files.writeString(film.resolve(name + " Film.mp4"), "not really a film");
        ImageIO.write(new BufferedImage(8, 4, BufferedImage.TYPE_INT_RGB), "png",
                film.resolve("thumbnail.png").toFile());
        ImageIO.write(new BufferedImage(8, 4, BufferedImage.TYPE_INT_RGB), "png",
                Files.createDirectories(movies.resolve("hero_images")).resolve("hero.png").toFile());
        Path pictures = Files.createDirectories(DIR.resolve(name + "-photos").resolve(name + " Album"));
        ImageIO.write(new BufferedImage(8, 4, BufferedImage.TYPE_INT_RGB), "png",
                pictures.resolve("one.png").toFile());

        return transaction.execute(status -> {
            Collection collection = collections.save(
                    new Collection(null, name + " Movies", movies.toString(), name + " tagline"));
            PhotoCollection photos = photoCollections.save(
                    new PhotoCollection(null, name + " Photos", pictures.getParent().toString()));

            MediaItem item = new MediaItem();
            item.setCollection(collection);
            item.setRelativePath(name + " Film/" + name + " Film.mp4");
            item.setTitle(name + " Film");
            item = items.save(item);

            Genre genre = new Genre();
            genre.setName(name + " Genre");
            genre.setNormalizedName(name.toLowerCase(Locale.ROOT) + " genre");
            genre = genres.save(genre);
            Studio studio = new Studio();
            studio.setName(name + " Studio");
            studio.setNormalizedName(name.toLowerCase(Locale.ROOT) + " studio");
            studio = studios.save(studio);
            Tag tag = new Tag();
            tag.setName(name + " Tag");
            tag.setNormalizedName(name.toLowerCase(Locale.ROOT) + " tag");
            tag = tags.save(tag);
            Person person = new Person();
            person.setName(name + " Actor");
            person.setNormalizedName(name.toLowerCase(Locale.ROOT) + " actor");
            person = people.save(person);

            MediaMetadata details = new MediaMetadata();
            details.setMediaItem(item);
            details.setPlot(name + " plot");
            details.getGenres().add(genre);
            details.getStudios().add(studio);
            metadata.save(details);
            MediaItemTag tagged = new MediaItemTag();
            tagged.setMediaItem(item);
            tagged.setTag(tag);
            itemTags.save(tagged);
            MediaItemPerson role = new MediaItemPerson();
            role.setMediaItem(item);
            role.setPerson(person);
            role.setRole("ACTOR");
            roles.save(role);

            return new Side(collection.getId(), photos.getId(), item.getId(), person.getId(),
                    genre.getId(), studio.getId(), tag.getId());
        });
    }

    // ---- calling the server ----

    private String url(String path) {
        return "http://127.0.0.1:" + port + path;
    }

    private HttpResponse<String> call(String method, String path, String cookie, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url(path)))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String cookie) throws Exception {
        return call("GET", path, cookie, null);
    }

    private static String session(HttpResponse<String> response) {
        assertEquals(200, response.statusCode(), response.body());
        String set = response.headers().firstValue("Set-Cookie").orElseThrow();
        assertTrue(set.contains("HttpOnly") && set.contains("SameSite=Lax"), set);
        return set.substring(0, set.indexOf(';'));
    }

    private HttpResponse<String> login(String username, String password) throws Exception {
        return call("POST", "/api/v1/auth/login", null,
                "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}");
    }

    private static String id(String json) {
        Matcher found = Pattern.compile("\"id\":\"([^\"]+)\"").matcher(json);
        assertTrue(found.find(), json);
        return found.group(1);
    }

    // ---- the tests, in the order things happen to an installation ----

    @Test
    @Order(1)
    void beforeSetupNothingIsAvailable() throws Exception {
        assertTrue(get("/api/v1/auth/status", null).body().contains("\"setupNeeded\":true"));
        for (String path : new String[]{"/api/v1/collections", "/api/v1/settings", "//api/v1/collections",
                "/api;x=1/v1/collections", "/%61pi/v1/collections", "/api/v1/folders", "/v3/api-docs"}) {
            int status = get(path, null).statusCode();
            assertTrue(status == 401 || status == 400 || status == 404, path + " gave " + status);
        }
    }

    @Test
    @Order(2)
    void theFirstAccountIsTheAdministratorAndKeepsWhatWasSaved() throws Exception {
        String short_ = "{\"username\":\"boss\",\"password\":\"short\"}";
        assertEquals(400, call("POST", "/api/v1/auth/setup", null, short_).statusCode());

        admin = session(call("POST", "/api/v1/auth/setup", null,
                "{\"username\":\"Boss\",\"displayName\":\"The Boss\",\"password\":\"" + PASSWORD + "\"}"));
        assertEquals(409, call("POST", "/api/v1/auth/setup", null,
                "{\"username\":\"other\",\"password\":\"" + PASSWORD + "\"}").statusCode());

        assertEquals(200, get("/api/v1/dashboard", admin).statusCode());
        assertTrue(get("/api/v1/playback/media-items/" + shown.item() + "/progress", admin)
                .body().contains("\"positionSeconds\":600"));
    }

    @Test
    @Order(3)
    void everyRouteHasARuleAndEveryRuleARoute() {
        Set<String> routes = new TreeSet<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : mappings.getHandlerMethods().entrySet()) {
            if (!entry.getValue().getBeanType().getName().startsWith("com.webvideoplayer.player")) {
                continue;
            }
            for (var method : entry.getKey().getMethodsCondition().getMethods()) {
                for (String pattern : entry.getKey().getPatternValues()) {
                    routes.add(method.name() + " " + pattern);
                }
            }
        }
        Set<String> ruled = new TreeSet<>(AccessRules.all().keySet());
        Set<String> unruled = new TreeSet<>(routes);
        unruled.removeAll(ruled);
        ruled.removeAll(routes);
        assertEquals(Set.of(), unruled, "routes with no line in AccessRules");
        assertEquals(Set.of(), ruled, "rules for routes that do not exist");
    }

    @Test
    @Order(4)
    void aMemberStartsWithATemporaryPasswordAndNothingToSee() throws Exception {
        HttpResponse<String> made = call("POST", "/api/v1/users", admin,
                "{\"username\":\"kid\",\"role\":\"MEMBER\",\"password\":\"temporary pass\"}");
        assertEquals(201, made.statusCode(), made.body());
        assertFalse(made.body().toLowerCase(Locale.ROOT).contains("hash"), made.body());
        memberId = id(made.body());

        String first = session(login("kid", "temporary pass"));
        assertEquals(403, get("/api/v1/collections", first).statusCode());
        member = session(call("PUT", "/api/v1/auth/password", first,
                "{\"currentPassword\":\"temporary pass\",\"newPassword\":\"" + PASSWORD + "\"}"));
        assertEquals(401, get("/api/v1/collections", first).statusCode(), "the old session ends");
        assertEquals("[]", get("/api/v1/collections", member).body());

        assertEquals(200, call("PUT", "/api/v1/users/" + memberId + "/access", admin,
                "{\"movieCollectionIds\":[\"" + shown.collection() + "\"],\"photoCollectionIds\":[\""
                        + shown.photos() + "\"]}").statusCode());
    }

    /** Every GET route a member may call, once with their own ids and once with the hidden ones. */
    @Test
    @Order(5)
    void nothingHiddenReachesAMemberByAnyRoute() throws Exception {
        // Something of the administrator's in the hidden side, which must stay theirs.
        assertEquals(200, call("PUT", "/api/v1/favorites/media-items/" + hidden.item(), admin, null).statusCode());
        assertEquals(200, call("PUT", "/api/v1/playback/media-items/" + hidden.item() + "/progress", admin,
                "{\"positionSeconds\":900,\"durationSeconds\":6000}").statusCode());

        adminPlaylist = id(call("POST", "/api/v1/playlists", admin, "{\"name\":\"Private list\"}").body());
        assertEquals(204, call("PUT", "/api/v1/playlists/" + adminPlaylist + "/media-items/" + hidden.item(),
                admin, null).statusCode());
        assertEquals(404, get("/api/v1/playlists/" + adminPlaylist, member).statusCode());
        assertEquals(404, call("DELETE", "/api/v1/playlists/" + adminPlaylist, member, null).statusCode());
        assertEquals("[]", get("/api/v1/playlists", member).body());

        WishlistEntry wish = new WishlistEntry();
        wish.setOwnerId(CurrentUser.FIRST_ADMIN_ID);
        wish.setTitle(SECRET + " wanted film");
        adminWish = wishes.save(wish).getId();
        assertEquals(404, get("/api/v1/wishlist/" + adminWish, member).statusCode());
        assertEquals(404, call("DELETE", "/api/v1/wishlist/" + adminWish, member, null).statusCode());

        List<String> leaks = new ArrayList<>();
        for (Map.Entry<String, AccessRules.Rule> entry : AccessRules.all().entrySet()) {
            if (!entry.getKey().startsWith("GET ") || entry.getValue().level() != AccessRules.Level.MEMBER) {
                continue;
            }
            String route = entry.getKey().substring(4);
            for (Side side : List.of(shown, hidden)) {
                for (String path : requests(route, side)) {
                    HttpResponse<String> response = get(path, member);
                    String body = response.body();
                    int status = response.statusCode();
                    if (body.contains(SECRET) && !path.contains(SECRET)) {
                        leaks.add(path + " showed a hidden name: " + body);
                    }
                    for (String id : List.of(hidden.collection(), hidden.photos(), hidden.item(), hidden.person())) {
                        if (status == 200 && body.contains(id)) {
                            leaks.add(path + " showed a hidden id");
                        }
                    }
                    if (side == hidden && !entry.getValue().guards().isEmpty() && status != 404) {
                        leaks.add(path + " answered " + status + " for something hidden");
                    }
                    if (status >= 500) {
                        leaks.add(path + " failed: " + status + " " + body);
                    }
                }
            }
        }
        assertEquals(List.of(), leaks);
        assertTrue(get("/api/v1/collections", member).body().contains("Alpha Movies"));
        assertFalse(get("/api/v1/collections", member).body().contains(DIR.getFileName().toString()),
                "a member is not told where things are on disk");
        assertTrue(get("/api/v1/search/results?q=Film", member).body().contains("Alpha Film"));
        assertTrue(get("/api/v1/photos/collections", member).body().contains("Alpha Photos"));
    }

    /** The sweep above proves nothing hidden shows; this, that the rest does. */
    @Test
    @Order(5)
    void exploreShowsStudiosAndActorsToWhoeverMaySeeThem() throws Exception {
        String explore = get("/api/v1/discovery/explore", member).body();
        assertTrue(explore.contains("Alpha Studio") && explore.contains("Alpha Actor"), explore);
        assertTrue(explore.contains("/api/v1/collections/thumbnail?mediaItemId="), explore);
        String studios = get("/api/v1/discovery/studios?page=0&size=1", member).body();
        assertTrue(studios.contains("Alpha Studio") && studios.contains("\"titleCount\":1"), studios);
        assertTrue(get("/api/v1/discovery/explore", admin).body().contains(SECRET + " Studio"));
    }

    /** A playlist of the administrator's, which a member must not be able to read. */
    private static String adminPlaylist;
    private static String adminWish;

    private static List<String> requests(String route, Side side) {
        String path = route
                .replace("{collectionId}", side.collection())
                .replace("{mediaItemId}", side.item())
                .replace("{personId}", side.person())
                .replace("{genreId}", side.genre())
                .replace("{studioId}", side.studio())
                .replace("{tagId}", side.tag())
                .replace("{bookmarkId}", "missing")
                .replace("{trackId}", "missing")
                .replace("{imageId}", "missing")
                .replace("{playlistId}", adminPlaylist)
                .replace("{entryId}", adminWish)
                .replace("{token}", "missing")
                .replace("{index}", "0")
                .replace("{pictureId}", "missing")
                .replace("{id}", route.contains("/photos/") ? side.photos() : side.collection());
        List<String> queries = switch (route) {
            case "/api/v1/collections/thumbnail", "/api/v1/collections/preview", "/api/v1/collections/poster",
                 "/api/v1/collections/video", "/api/v1/collections/metadata", "/api/v1/collections/backdrop" ->
                    List.of("?mediaItemId=" + side.item());
            case "/api/v1/collections/hero-image" -> List.of("?collectionId=" + side.collection());
            case "/api/v1/search/suggestions" -> List.of("?q=Film", "?q=Actor", "?q=Alpha", "?q=Studio");
            case "/api/v1/search/results" -> List.of("?q=Film", "?q=Actor", "?q=plot");
            case "/api/v1/photos/search" -> List.of("?q=Album", "?q=one");
            case "/api/v1/discovery/actors" -> List.of("", "?query=Actor");
            default -> List.of("");
        };
        return queries.stream().map(q -> path + q).toList();
    }

    @Test
    @Order(5)
    void theAssistantTellsTheModelAndTheMemberNothingHidden() throws Exception {
        List<String> sent = new ArrayList<>();
        when(llm.isConfigured()).thenReturn(true);
        when(llm.complete(anyList(), anyBoolean())).thenAnswer(call -> {
            List<LlmProvider.LlmMessage> messages = call.getArgument(0);
            messages.forEach(message -> sent.add(message.content()));
            return "{\"action\":\"search\",\"searchTerms\":[\"Film\"]}";
        });

        HttpResponse<String> found = call("POST", "/api/v1/assistant/chat", member,
                "{\"message\":\"show me every film\"}");
        assertEquals(200, found.statusCode(), found.body());
        assertTrue(found.body().contains("Alpha Film"), found.body());
        assertFalse(found.body().contains(SECRET), found.body());
        assertFalse(sent.isEmpty());
        assertTrue(sent.stream().noneMatch(text -> text.contains(SECRET)), sent.toString());
        assertEquals(404, call("POST", "/api/v1/assistant/chat", member,
                "{\"playActorId\":\"" + hidden.person() + "\"}").statusCode());

        when(llm.complete(anyList(), anyBoolean())).thenReturn("{\"action\":\"import\"}");
        assertTrue(call("POST", "/api/v1/assistant/chat", member, "{\"message\":\"add D:/x.mkv\"}").body()
                .contains("Only an administrator"));
    }

    @Test
    @Order(6)
    void aMemberChangesOnlyTheirOwnThings() throws Exception {
        for (Map.Entry<String, AccessRules.Rule> entry : AccessRules.all().entrySet()) {
            if (entry.getValue().level() != AccessRules.Level.ADMIN) {
                continue;
            }
            String[] route = entry.getKey().split(" ");
            String path = URLEncoder.encode("x", StandardCharsets.UTF_8);
            String filled = route[1].replaceAll("\\{imageType[^}]*}", "image").replaceAll("\\{[^}]+}", path);
            int status = call(route[0], filled, member, "{}").statusCode();
            // Multipart routes refuse the content type before anyone is asked who they are.
            assertTrue(status == 403 || status == 415, entry.getKey() + " gave " + status);
        }
        assertEquals(403, call("PUT", "/api/v1/settings", member,
                "{\"settings\":{\"previews.fasterCreation\":true}}").statusCode());
        assertEquals(200, call("PUT", "/api/v1/settings", member,
                "{\"settings\":{\"playback.defaultMuted\":false}}").statusCode());
        assertTrue(get("/api/v1/settings", member).body().contains("\"defaultMuted\":false"));
        assertTrue(get("/api/v1/settings", admin).body().contains("\"defaultMuted\":true"));
    }

    @Test
    @Order(7)
    void progressAndFavouritesBelongToEachPerson() throws Exception {
        String progress = "/api/v1/playback/media-items/" + shown.item() + "/progress";
        assertEquals(404, get(progress, member).statusCode());
        assertEquals(200, call("PUT", progress, member,
                "{\"positionSeconds\":1200,\"durationSeconds\":6000}").statusCode());
        assertTrue(get(progress, member).body().contains("\"positionSeconds\":1200"));
        assertTrue(get(progress, admin).body().contains("\"positionSeconds\":600"));

        assertEquals(200, call("PUT", "/api/v1/favorites/media-items/" + shown.item(), member, null).statusCode());
        assertTrue(get("/api/v1/favorites/ids", member).body().contains(shown.item()));
        assertFalse(get("/api/v1/favorites/ids", admin).body().contains(shown.item()));
    }

    @Test
    @Order(7)
    void eachPersonHasTheirOwnPictureStoredUnreadably() throws Exception {
        // Actor picture storage must be there, or nothing is written beside it.
        Files.createDirectories(DIR.resolve("profiles"));
        Path marker = DIR.resolve("profiles").resolve(".cinebox-profile-storage");
        if (!Files.exists(marker)) {
            Files.writeString(marker, "test");
        }
        assertEquals(404, get("/api/v1/auth/avatar", member).statusCode());
        assertEquals(200, upload("/api/v1/auth/avatar", member, picture()).statusCode());
        assertEquals(200, get("/api/v1/auth/avatar", member).statusCode());
        assertTrue(get("/api/v1/auth/status", member).body().contains("/api/v1/auth/avatar?v="));
        assertEquals(404, get("/api/v1/auth/avatar", admin).statusCode());
        assertTrue(get("/api/v1/users", admin).body().contains("/api/v1/users/" + memberId + "/avatar?v="));
        assertEquals(200, get("/api/v1/users/" + memberId + "/avatar", admin).statusCode());
        assertEquals(403, upload("/api/v1/users/local/avatar", member, picture()).statusCode());

        try (var files = Files.walk(DIR.resolve("user-profiles"))) {
            List<String> names = files.filter(Files::isRegularFile).map(f -> f.getFileName().toString()).toList();
            assertTrue(names.contains("profile.cbx"), names.toString());
        }
        assertEquals(400, upload("/api/v1/auth/avatar", member, "not a picture".getBytes()).statusCode());
        assertEquals(204, call("DELETE", "/api/v1/auth/avatar", member, null).statusCode());
        assertEquals(404, get("/api/v1/auth/avatar", member).statusCode());
    }

    private static byte[] picture() throws IOException {
        var out = new java.io.ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    private HttpResponse<String> upload(String path, String cookie, byte[] bytes) throws Exception {
        var body = new java.io.ByteArrayOutputStream();
        body.write(("--b\r\nContent-Disposition: form-data; name=\"file\"; filename=\"me.png\"\r\n"
                + "Content-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(bytes);
        body.write("\r\n--b--\r\n".getBytes(StandardCharsets.UTF_8));
        return http.send(HttpRequest.newBuilder(URI.create(url(path)))
                .header("Cookie", cookie)
                .header("Content-Type", "multipart/form-data; boundary=b")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @Order(8)
    void severalPeopleCanSaveAtOnce() throws Exception {
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 80; i++) {
                String cookie = i % 2 == 0 ? admin : member;
                int position = 100 + i;
                String favourite = "/api/v1/favorites/media-items/" + shown.item();
                results.add(pool.submit(() -> call("PUT",
                        "/api/v1/playback/media-items/" + shown.item() + "/progress", cookie,
                        "{\"positionSeconds\":" + position + ",\"durationSeconds\":6000}").statusCode()));
                results.add(pool.submit(() -> call(position % 4 < 2 ? "PUT" : "DELETE", favourite, cookie, null)
                        .statusCode()));
            }
            for (Future<Integer> result : results) {
                assertEquals(200, result.get());
            }
        }
    }

    @Test
    @Order(9)
    void anotherSiteCannotMakeChanges() throws Exception {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/auth/logout")))
                .header("Origin", "http://evil.example")
                .header("Cookie", admin)
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, response.statusCode());
        assertEquals(200, get("/api/v1/dashboard", admin).statusCode());
    }

    @Test
    @Order(9)
    void aNewPasswordKeepsTheStaySignedInChoice() throws Exception {
        assertEquals(201, call("POST", "/api/v1/users", admin,
                "{\"username\":\"guest\",\"password\":\"temporary pass\"}").statusCode());

        // Without "keep me signed in" the cookie still ends with the browser after the change.
        String shared = session(login("guest", "temporary pass"));
        HttpResponse<String> changed = changePassword(shared, "temporary pass", PASSWORD);
        String cookie = session(changed);
        assertFalse(changed.headers().firstValue("Set-Cookie").orElseThrow().contains("Max-Age"));

        HttpResponse<String> kept = call("POST", "/api/v1/auth/login", null,
                "{\"username\":\"guest\",\"password\":\"" + PASSWORD + "\",\"remember\":true}");
        HttpResponse<String> again = changePassword(session(kept), PASSWORD, PASSWORD + " two");
        assertTrue(again.headers().firstValue("Set-Cookie").orElseThrow().contains("Max-Age"));
        assertEquals(401, get("/api/v1/collections", cookie).statusCode());

        // Guessing the current password is limited like signing in.
        String open = session(again);
        for (int i = 0; i < 5; i++) {
            assertEquals(400, changePassword(open, "wrong guess " + i, PASSWORD).statusCode());
        }
        assertEquals(429, changePassword(open, PASSWORD + " two", PASSWORD).statusCode());
    }

    private HttpResponse<String> changePassword(String cookie, String current, String next) throws Exception {
        return call("PUT", "/api/v1/auth/password", cookie,
                "{\"currentPassword\":\"" + current + "\",\"newPassword\":\"" + next + "\"}");
    }

    @Test
    @Order(9)
    void anAdministratorRecoversAForgottenPasswordWithTheCode() throws Exception {
        HttpResponse<String> made = call("POST", "/api/v1/users", admin,
                "{\"username\":\"helper\",\"role\":\"ADMIN\",\"password\":\"temporary pass\"}");
        String helper = session(changePassword(session(login("helper", "temporary pass")),
                "temporary pass", PASSWORD));
        assertTrue(get("/api/v1/auth/status", helper).body().contains("\"recoveryCodeNeeded\":true"));

        String code = recoveryCode(call("POST", "/api/v1/auth/recovery-code", helper, "{}"));
        assertEquals(204, call("POST", "/api/v1/auth/recovery-code/saved", helper, null).statusCode());
        assertTrue(get("/api/v1/auth/status", helper).body().contains("\"recoveryCodeNeeded\":false"));
        // A saved code is not replaced without the password.
        assertEquals(400, call("POST", "/api/v1/auth/recovery-code", helper, "{}").statusCode());

        assertEquals(401, recover("helper", "AAAAA-AAAAA-AAAAA-AAAAA").statusCode());
        assertEquals(401, recover("nobody", code).statusCode());
        HttpResponse<String> recovered = recover("helper", code.toLowerCase(Locale.ROOT).replace("-", " "));
        session(recovered);
        assertTrue(recovered.body().contains("\"recoveryCodeNeeded\":true"), recovered.body());
        assertEquals(401, get("/api/v1/collections", helper).statusCode(), "other browsers are signed out");
        session(login("helper", PASSWORD + " recovered"));
        assertEquals(401, recover("helper", code).statusCode(), "a code works once");

        assertEquals(204, call("DELETE", "/api/v1/users/" + id(made.body()), admin, null).statusCode());
    }

    private HttpResponse<String> recover(String username, String code) throws Exception {
        return call("POST", "/api/v1/auth/recover", null, "{\"username\":\"" + username + "\",\"code\":\""
                + code + "\",\"newPassword\":\"" + PASSWORD + " recovered\"}");
    }

    private static String recoveryCode(HttpResponse<String> response) {
        Matcher found = Pattern.compile("\"code\":\"([A-Z0-9-]{23})\"").matcher(response.body());
        assertTrue(found.find(), response.body());
        return found.group(1);
    }

    @Test
    @Order(9)
    void anUploadFromNobodyIsRefusedBeforeItIsRead() throws Exception {
        assertEquals(401, upload("/api/v1/auth/avatar", "none=1", picture()).statusCode());
        assertEquals(401, upload("/api/v1/people/x/profile/image", "none=1", picture()).statusCode());
    }

    @Test
    @Order(10)
    void disablingSignsSomeoneOutAndTheLastAdministratorStays() throws Exception {
        assertEquals(409, call("PUT", "/api/v1/users/local", admin, "{\"enabled\":false}").statusCode());
        assertEquals(409, call("PUT", "/api/v1/users/local", admin, "{\"role\":\"MEMBER\"}").statusCode());
        assertEquals(200, call("PUT", "/api/v1/users/" + memberId, admin, "{\"enabled\":false}").statusCode());
        assertEquals(401, get("/api/v1/collections", member).statusCode());
        assertEquals(401, login("kid", PASSWORD).statusCode());
        assertEquals(204, call("DELETE", "/api/v1/users/" + memberId, admin, null).statusCode());
        assertFalse(get("/api/v1/users", admin).body().contains("kid"));
    }

    @Test
    @Order(11)
    void aForgottenAdminPasswordCanBeResetFromTheComputer() throws Exception {
        // The last resort: an empty file beside the database, answered once.
        Path request = DIR.resolve(PasswordReset.FILE);
        Files.createFile(request);
        passwordReset.resetIfAsked();
        String answer = Files.readString(request);
        Matcher written = Pattern.compile("Password:\\s+(\\S+)").matcher(answer);
        assertTrue(written.find(), answer);
        session(login("boss", written.group(1)));
        passwordReset.resetIfAsked();
        assertEquals(answer, Files.readString(request));
        PasswordReset.Temporary first = passwordReset.resetAdmin().orElseThrow();
        String restored = session(login("boss", first.password()));
        String before = session(changePassword(restored, first.password(), PASSWORD));
        PasswordReset.Temporary temporary = passwordReset.resetAdmin().orElseThrow();

        assertEquals("boss", temporary.username());
        assertEquals(401, get("/api/v1/collections", before).statusCode());
        assertEquals(401, login("boss", PASSWORD).statusCode());
        String after = session(login("boss", temporary.password()));
        assertEquals(403, get("/api/v1/collections", after).statusCode());

        // The refusal says why, so the screen can show it.
        HttpResponse<String> same = call("PUT", "/api/v1/auth/password", after,
                "{\"currentPassword\":\"wrong password\",\"newPassword\":\"" + PASSWORD + "\"}");
        assertTrue(same.body().contains("\"message\""), same.body());
        assertEquals(200, call("PUT", "/api/v1/auth/password", after,
                "{\"currentPassword\":\"" + temporary.password() + "\",\"newPassword\":\"" + PASSWORD + "\"}")
                .statusCode());
    }

    @Test
    @Order(12)
    void signingOutEndsTheSessionAndGuessingIsSlowedDown() throws Exception {
        String again = session(login("boss", PASSWORD));
        assertEquals(204, call("POST", "/api/v1/auth/logout", again, null).statusCode());
        assertEquals(401, get("/api/v1/collections", again).statusCode());

        for (int i = 0; i < 5; i++) {
            assertEquals(401, login("boss", "wrong password " + i).statusCode());
        }
        assertEquals(429, login("boss", PASSWORD).statusCode());
    }

    @Test
    @Order(8)
    void theProfileSummaryIsOnlyWhatThatPersonCanOpen() throws Exception {
        HttpResponse<String> mine = get("/api/v1/playback/summary", member);
        assertEquals(200, mine.statusCode());
        assertTrue(mine.body().contains("memberSince"), mine.body());
        assertFalse(mine.body().contains(SECRET), mine.body());
        assertEquals(401, get("/api/v1/playback/summary", null).statusCode());
    }

    @Test
    @Order(8)
    void anAdministratorCanRenameSomeoneToAFreeUserName() throws Exception {
        userAdmin.create("taken.name", "Taken", Role.MEMBER, PASSWORD);
        String id = userAdmin.create("rename.me", "Rename", Role.MEMBER, PASSWORD).id();
        String check = "/api/v1/users/username-available?id=" + id + "&username=";

        assertTrue(get(check + "Taken.Name", admin).body().contains("false"));
        assertTrue(get(check + "fresh.name", admin).body().contains("true"));
        assertTrue(get(check + "rename.me", admin).body().contains("true"));
        assertEquals(400, get(check + "no", admin).statusCode());
        assertEquals(403, get(check + "fresh.name", member).statusCode());
        assertEquals(401, get(check + "fresh.name", null).statusCode());

        assertEquals(409, call("PUT", "/api/v1/users/" + id, admin, "{\"username\":\"taken.name\"}").statusCode());
        assertEquals(200, call("PUT", "/api/v1/users/" + id, admin, "{\"username\":\"Fresh.Name\"}").statusCode());
        assertEquals(401, login("rename.me", PASSWORD).statusCode());
        assertEquals(200, login("fresh.name", PASSWORD).statusCode());
    }

    @Test
    @Order(8)
    void eachPersonWritesTheirOwnBio() throws Exception {
        assertEquals(204, call("PUT", "/api/v1/auth/bio", member, "{\"bio\":\"  Likes old films.  \"}").statusCode());
        assertTrue(get("/api/v1/auth/status", member).body().contains("\"bio\":\"Likes old films.\""));
        assertFalse(get("/api/v1/auth/status", admin).body().contains("Likes old films."));

        assertEquals(400, call("PUT", "/api/v1/auth/bio", member, "{\"bio\":\"" + "a".repeat(6001) + "\"}").statusCode());
        assertEquals(204, call("PUT", "/api/v1/auth/bio", member, "{\"bio\":\"" + "a".repeat(6000) + "\"}").statusCode());
        assertEquals(401, call("PUT", "/api/v1/auth/bio", null, "{\"bio\":\"x\"}").statusCode());

        assertEquals(204, call("PUT", "/api/v1/auth/bio", member, "{\"bio\":\"   \"}").statusCode());
        assertTrue(get("/api/v1/auth/status", member).body().contains("\"bio\":null"));
    }

    @Test
    @Order(900)
    void aScanLetsOthersSaveWhileItRuns() throws Exception {
        Path folder = Files.createDirectories(DIR.resolve("long-scan"));
        for (int i = 1; i <= 3; i++) {
            film(folder, "Scanned " + i);
        }
        Collection made = collections.save(new Collection(null, "Long scan", folder.toString(), "t"));
        var other = Executors.newSingleThreadExecutor();
        try {
            // After each movie, someone else writes. This fails while the scan holds the database.
            catalog.synchronizeCollection(made.getId(), (done, total) -> write(other, "Saved " + done));
            assertEquals(3, items.findByCollection_IdOrderByTitleAsc(made.getId()).size());

            Files.delete(folder.resolve("Scanned 2").resolve("Scanned 2.mp4"));
            Files.delete(folder.resolve("Scanned 2"));
            catalog.synchronizeCollection(made.getId(), (done, total) -> write(other, "Again " + done));
            assertEquals(List.of("Scanned 1", "Scanned 3"), items.findByCollection_IdOrderByTitleAsc(made.getId())
                    .stream().map(MediaItem::getTitle).toList());

            // Removed during a scan: nothing more is saved under it.
            film(folder, "Scanned 4");
            film(folder, "Scanned 5");
            catalog.synchronizeCollection(made.getId(), (done, total) -> {
                if (done == 3) {
                    transaction.executeWithoutResult(status -> {
                        items.deleteAll(items.findByCollection_IdOrderByTitleAsc(made.getId()));
                        collections.deleteById(made.getId());
                    });
                }
            });
            assertTrue(items.findByCollection_IdOrderByTitleAsc(made.getId()).isEmpty());
        } finally {
            other.shutdownNow();
        }
    }

    private void film(Path collection, String name) throws IOException {
        Path film = Files.createDirectories(collection.resolve(name));
        // The scan reads each duration, so this must be real media: one second of silence.
        // The reader goes by the content, not the name.
        ByteBuffer wave = ByteBuffer.allocate(8044).order(ByteOrder.LITTLE_ENDIAN);
        wave.put("RIFF".getBytes()).putInt(8036).put("WAVEfmt ".getBytes()).putInt(16)
                .putShort((short) 1).putShort((short) 1).putInt(8000).putInt(8000)
                .putShort((short) 1).putShort((short) 8).put("data".getBytes()).putInt(8000);
        Files.write(film.resolve(name + ".mp4"), wave.array());
    }

    private void write(java.util.concurrent.ExecutorService other, String name) {
        try {
            other.submit(() -> {
                Tag tag = new Tag();
                tag.setName(name);
                tag.setNormalizedName(name.toLowerCase(Locale.ROOT));
                tags.save(tag);
            }).get();
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }
    }

    @Test
    @Order(901)
    void resettingAnAdministratorsPasswordDropsTheirRecoveryCode() {
        var account = userAdmin.create("second.admin", "Second", Role.ADMIN, PASSWORD);
        User user = accounts.findById(account.id()).orElseThrow();
        user.setRecoveryHash("a hash of an old code");
        user.setRecoverySaved(true);
        accounts.save(user);

        userAdmin.resetPassword(account.id(), "another long password");

        User after = accounts.findById(account.id()).orElseThrow();
        assertNull(after.getRecoveryHash());
        assertNull(after.getRecoverySaved());
    }

}
