package com.wingman.app.backup

/** Why an export or a restore didn't work. Every [message] is plain enough to show as it is. */
sealed class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause) {

    /** The file is encrypted and no passphrase was given: ask for one, then try again. */
    class PassphraseRequired : BackupException("This backup is locked. Enter its passphrase to open it.")

    /** The passphrase doesn't open it (or the encrypted file was changed: GCM can't tell the two apart). */
    class WrongPassphrase(cause: Throwable? = null) :
        BackupException("That passphrase doesn't open this backup. Check it and try again.", cause)

    /** Not something Wingman wrote. */
    class NotABackup : BackupException("That file isn't a Wingman backup.")

    /** Written by a newer Wingman, with a format this one doesn't know. */
    class TooNew : BackupException("This backup is from a newer version of Wingman. Update the app, then try again.")

    /** Looks like a backup but parts are missing or invalid; [detail] says what, for the log. */
    class Damaged(val detail: String, cause: Throwable? = null) :
        BackupException("This backup is damaged or incomplete, so I didn't restore anything ($detail).", cause)

    /** Bigger than any real backup could be; refused before reading it all into memory. */
    class TooLarge : BackupException("That file is far too big to be a Wingman backup.")

    /** The passphrase for a new encrypted backup is too short. */
    class WeakPassphrase : BackupException("Use a passphrase of at least $MIN_PASSPHRASE_LENGTH characters.")

    /** Reading or writing the file failed (storage full, the file went away, no app to save it). */
    class FileProblem(cause: Throwable) :
        BackupException("I couldn't use that file (${cause.message ?: cause.javaClass.simpleName}).", cause)

    companion object {
        const val MIN_PASSPHRASE_LENGTH = 8
    }
}
