package com.webvideoplayer.player.utils;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.EnumSet;
import java.util.List;

/** Restricts a secret file to its owner, on Windows (ACL) and POSIX. */
public final class OwnerOnlyFiles {

    private OwnerOnlyFiles() {
    }

    public static void restrict(Path file) throws IOException {
        AclFileAttributeView acl =
                Files.getFileAttributeView(file, AclFileAttributeView.class);
        if (acl != null) {
            AclEntry ownerOnly = AclEntry.newBuilder()
                    .setType(AclEntryType.ALLOW)
                    .setPrincipal(acl.getOwner())
                    .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                    .build();
            acl.setAcl(List.of(ownerOnly));
            return;
        }
        try {
            Files.setPosixFilePermissions(
                    file, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException ex) {
            throw new FileSystemException(file.toString(), null,
                    "Could not restrict key file permissions");
        }
    }
}
