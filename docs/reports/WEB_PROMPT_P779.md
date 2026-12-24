# Web prompt: P779, who may change somebody else's profile photo

Paste into a web session. On the iPhone's Edit user a small camera on the person's photo changes it (take one, or choose one; there is no remove). Android now has the same. No rulebook function answers who may, and the iPhone and the security rules disagree about one group.

Where it is decided today:

- **iPhone:** `canUploadProfilePhoto` in `Views/ManageUsersView.swift`: whoever may edit the person (`editUserAccess(...).canEdit`), so also a manager with the Operatives permission, for an operative of theirs.
- **Security rules:** `storage.rules` (`organizations/{org}/userProfiles/{uid}/profile.jpg`) lets the person or an admin write it, and `firestore.rules` does not let that manager change `profilePhotoURL` on the person's `users` document. So that manager sees the camera on the iPhone and the photo is always refused.
- **Rulebook:** §24 says the photo is "replaced by the person or an admin". `fileDeletePermission` answers that for deleting the file; nothing answers it for changing the photo.
- **Web:** has no change of another person's photo.
- **Android:** `editUserAccess(...).canEdit` and, on the photo's own path, `fileDeletePermission`. So admins only, as the security rules.

Please:

1. **For the owner to decide:** may a manager with the Operatives permission change the photo of an operative they look after? If yes, `storage.rules` and the `users` update rule need to allow it. If no, the iPhone should hide the camera for them.
2. **Put the answer in the rulebook,** for example `editUserAccess(...).sections.photo`, so that all three apps ask the same function.

Needed: the field or function, contract samples (admin, the Super Admin as the person, the person themselves, that manager for an operative of theirs and for somebody else's, an operative), and the rulebook version.

Until then Android shows the camera to admins only.
