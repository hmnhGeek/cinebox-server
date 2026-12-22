package com.webvideoplayer.player.auth;

import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Accounts, for administrators. */
@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserAdminService users;

    public UserController(UserAdminService users) {
        this.users = users;
    }

    public record CreateRequest(String username, String displayName, Role role, String password) {
    }

    public record UpdateRequest(String username, String displayName, Role role, Boolean enabled) {
    }

    public record PasswordRequest(String password) {
    }

    /** The "shown" lists are the collections that were on screen; only those grants can be removed. */
    public record AccessRequest(List<String> shownMovieCollectionIds, List<String> movieCollectionIds,
                                List<String> shownPhotoCollectionIds, List<String> photoCollectionIds) {
    }

    @GetMapping
    public List<UserAdminService.Account> list() {
        return users.list();
    }

    public record Availability(boolean available) {
    }

    /** {@code id} is the account being renamed, whose own name counts as free. */
    @GetMapping("/username-available")
    public Availability usernameAvailable(@RequestParam String username,
                                          @RequestParam(required = false) String id) {
        return new Availability(users.usernameAvailable(username, id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public UserAdminService.Account create(@RequestBody CreateRequest body) {
        return users.create(body.username(), body.displayName(), body.role(), body.password());
    }

    @PutMapping("/{id}")
    public UserAdminService.Account update(@PathVariable String id, @RequestBody UpdateRequest body) {
        return users.update(id, body.username(), body.displayName(), body.role(), body.enabled());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String id) {
        users.delete(id);
    }

    @PutMapping("/{id}/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetPassword(@PathVariable String id, @RequestBody PasswordRequest body) {
        users.resetPassword(id, body.password());
    }

    @GetMapping("/{id}/avatar")
    public ResponseEntity<byte[]> avatar(@PathVariable String id) {
        return Avatars.send(users.avatar(id));
    }

    @PutMapping(value = "/{id}/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public UserAdminService.Account setAvatar(@PathVariable String id,
                                              @RequestParam("file") MultipartFile file) {
        return users.setAvatar(id, file);
    }

    @DeleteMapping("/{id}/avatar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeAvatar(@PathVariable String id) {
        users.removeAvatar(id);
    }

    @PutMapping("/{id}/access")
    public UserAdminService.Account access(@PathVariable String id, @RequestBody AccessRequest body) {
        return users.setAccess(id, body.shownMovieCollectionIds(), body.movieCollectionIds(),
                body.shownPhotoCollectionIds(), body.photoCollectionIds());
    }
}
