package com.webvideoplayer.player.auth;

import com.webvideoplayer.player.repositories.FavoriteRepository;
import com.webvideoplayer.player.repositories.PhotoFavoriteRepository;
import com.webvideoplayer.player.repositories.PlaylistItemRepository;
import com.webvideoplayer.player.repositories.PlaylistRepository;
import com.webvideoplayer.player.repositories.WatchProgressRepository;
import lombok.RequiredArgsConstructor;
import com.webvideoplayer.player.services.impl.ProfileImageCipher;
import com.webvideoplayer.player.services.impl.UserAvatarStorage;
import com.webvideoplayer.player.services.impl.WishlistPictures;
import com.webvideoplayer.player.entities.WishlistEntry;
import com.webvideoplayer.player.repositories.WishlistEntryRepository;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/** What an administrator does to accounts. */
@Service
@RequiredArgsConstructor
@Transactional
public class UserAdminService {

    private final UserRepository users;
    private final UserAvatarStorage avatars;
    private final UserSessionRepository sessions;
    private final CollectionGrantRepository grants;
    private final UserSettingRepository settings;
    private final WatchProgressRepository progress;
    private final FavoriteRepository favorites;
    private final PhotoFavoriteRepository photoFavorites;
    private final PlaylistRepository playlists;
    private final com.webvideoplayer.player.repositories.DiaryEntryRepository diaryEntries;
    private final com.webvideoplayer.player.repositories.MediaRatingRepository ratings;
    private final com.webvideoplayer.player.repositories.MediaBookmarkRepository bookmarks;
    private final PlaylistItemRepository playlistItems;
    private final WishlistEntryRepository wishlist;
    private final WishlistPictures wishlistPictures;
    private final Accounts accounts;

    public record Account(String id, String username, String displayName, Role role, boolean enabled,
                          boolean mustChangePassword, Instant lastLoginAt,
                          List<String> movieCollectionIds, List<String> photoCollectionIds, String avatar) {
    }

    @Transactional(readOnly = true)
    public List<Account> list() {
        return users.findAllByOrderByUsernameAsc().stream().map(this::toAccount).toList();
    }

    public Account create(String username, String displayName, Role role, String password) {
        String name = accounts.username(username);
        if (users.existsByUsername(name)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That user name is taken.");
        }
        User user = new User();
        user.setId(UUID.randomUUID().toString());
        user.setUsername(name);
        user.setDisplayName(accounts.displayName(displayName, name));
        user.setRole((role == null ? Role.MEMBER : role).name());
        user.setPasswordHash(accounts.hash(password));
        user.setMustChangePassword(true);
        user.setCreatedAt(Instant.now());
        return toAccount(users.save(user));
    }

    public boolean usernameAvailable(String entered, String id) {
        return users.findByUsername(accounts.username(entered))
                .map(holder -> holder.getId().equals(id))
                .orElse(true);
    }

    /** A null {@code username} leaves it as it is. */
    public Account update(String id, String username, String displayName, Role role, Boolean enabled) {
        User user = find(id);
        Role newRole = role == null ? user.roleValue() : role;
        boolean newEnabled = enabled == null ? user.isEnabled() : enabled;
        if (newRole != Role.ADMIN || !newEnabled) {
            keepAnAdmin(user);
        }
        boolean signOut = newRole != user.roleValue() || !newEnabled;
        if (username != null) {
            String name = accounts.username(username);
            if (!usernameAvailable(name, id)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "That user name is taken.");
            }
            user.setUsername(name);
        }
        user.setDisplayName(accounts.displayName(displayName, user.getDisplayName()));
        user.setRole(newRole.name());
        user.setEnabled(newEnabled);
        if (newRole != Role.ADMIN) {
            user.clearRecovery();
        }
        if (signOut) {
            sessions.deleteByUserId(id);
        }
        return toAccount(users.save(user));
    }

    /** A temporary password: the person chooses their own when they next sign in. */
    public void resetPassword(String id, String password) {
        User user = find(id);
        user.setPasswordHash(accounts.hash(password));
        user.setMustChangePassword(true);
        // A code made by whoever had the old password must not outlive it.
        user.clearRecovery();
        users.save(user);
        sessions.deleteByUserId(id);
    }

    /** The account and everything that was only theirs. No collection or file is touched. */
    public ProfileImageCipher.Decrypted avatar(String id) {
        return avatars.read(find(id).getId());
    }

    public Account setAvatar(String id, MultipartFile file) {
        User user = find(id);
        avatars.store(user.getId(), file);
        return toAccount(user);
    }

    public void removeAvatar(String id) {
        avatars.remove(find(id).getId());
    }

    public void delete(String id) {
        User user = find(id);
        if (CurrentUser.FIRST_ADMIN_ID.equals(id)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The first administrator cannot be deleted. It can be disabled.");
        }
        keepAnAdmin(user);
        sessions.deleteByUserId(id);
        grants.deleteByUserId(id);
        settings.deleteByUserId(id);
        progress.deleteByOwnerId(id);
        favorites.deleteByOwnerId(id);
        photoFavorites.deleteByOwnerId(id);
        playlistItems.deleteItemsOfOwner(id);
        playlists.deleteByOwnerId(id);
        diaryEntries.deleteByOwnerId(id);
        ratings.deleteByOwnerId(id);
        bookmarks.deleteByOwnerId(id);
        for (WishlistEntry wanted : wishlist.findByOwnerIdOrderByCreatedAtDesc(id)) {
            wishlist.delete(wanted);
            try {
                wishlistPictures.remove(wanted.getId());
            } catch (ResponseStatusException unavailable) {
                // As with the avatar: an unreadable picture under an opaque name stays behind.
            }
        }
        users.delete(user);
        try {
            avatars.remove(id);
        } catch (ResponseStatusException unavailable) {
            // The account still goes; an unreadable picture under an opaque name stays behind.
        }
    }

    /**
     * Replaces what a member may see among the collections the administrator was shown. Grants for
     * any other collection (one whose folder is unavailable just now) are left as they are.
     */
    public Account setAccess(String id, List<String> shownMovie, List<String> movie,
                             List<String> shownPhoto, List<String> photo) {
        User user = find(id);
        replace(id, CollectionGrant.MOVIE, shownMovie, movie);
        replace(id, CollectionGrant.PHOTO, shownPhoto, photo);
        return toAccount(user);
    }

    private void replace(String userId, String kind, List<String> shown, List<String> granted) {
        LinkedHashSet<String> wanted = new LinkedHashSet<>(granted == null ? List.of() : granted);
        for (CollectionGrant grant : grants.findByUserId(userId)) {
            if (!grant.getKind().equals(kind)) {
                continue;
            }
            if (wanted.remove(grant.getCollectionId())) {
                continue;
            }
            if (shown != null && shown.contains(grant.getCollectionId())) {
                grants.delete(grant);
            }
        }
        wanted.forEach(collectionId -> grants.save(new CollectionGrant(userId, kind, collectionId)));
    }

    private void keepAnAdmin(User user) {
        if (user.roleValue() == Role.ADMIN && user.isEnabled()
                && users.countByRoleAndEnabledTrue(Role.ADMIN.name()) <= 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "CineBox needs at least one administrator who can sign in.");
        }
    }

    private User find(String id) {
        return users.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
    }

    private Account toAccount(User user) {
        List<CollectionGrant> own = grants.findByUserId(user.getId());
        return new Account(user.getId(), user.getUsername(), user.getDisplayName(), user.roleValue(),
                user.isEnabled(), user.isMustChangePassword(), user.getLastLoginAt(),
                own.stream().filter(g -> CollectionGrant.MOVIE.equals(g.getKind()))
                        .map(CollectionGrant::getCollectionId).toList(),
                own.stream().filter(g -> CollectionGrant.PHOTO.equals(g.getKind()))
                        .map(CollectionGrant::getCollectionId).toList(),
                Avatars.url(avatars, user.getId(), "/api/v1/users/" + user.getId() + "/avatar"));
    }
}
