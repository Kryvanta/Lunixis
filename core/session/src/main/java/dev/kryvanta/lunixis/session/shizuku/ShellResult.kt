// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis.session.shizuku

import android.os.Parcel
import android.os.Parcelable

/**
 * Result of a shell command returned from [LunixisShellService] over Shizuku Binder.
 */
class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
) : Parcelable {
    val isSuccess: Boolean get() = exitCode == 0

    override fun toString(): String = "ShellResult(exitCode=$exitCode, stdout=$stdout, stderr=$stderr)"

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(exitCode)
        dest.writeString(stdout)
        dest.writeString(stderr)
    }

    companion object {
        const val EXIT_TIMEOUT = -1
        const val EXIT_ERROR = -2

        @JvmField
        val CREATOR: Parcelable.Creator<ShellResult> = object : Parcelable.Creator<ShellResult> {
            override fun createFromParcel(source: Parcel): ShellResult =
                ShellResult(
                    source.readInt(),
                    source.readString().orEmpty(),
                    source.readString().orEmpty(),
                )

            override fun newArray(size: Int): Array<ShellResult?> = arrayOfNulls(size)
        }
    }
}
