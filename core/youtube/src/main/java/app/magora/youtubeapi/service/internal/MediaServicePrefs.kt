package app.magora.youtubeapi.service.internal

import android.annotation.SuppressLint
import app.magora.mediaserviceinterfaces.SignInService.OnAccountChange
import app.magora.mediaserviceinterfaces.oauth.Account
import app.magora.sharedutils.misc.WeakHashSet
import app.magora.sharedutils.prefs.SharedPreferencesBase
import app.magora.youtubeapi.app.AppService
import app.magora.youtubeapi.service.YouTubeSignInService

private const val PREF_NAME = "yt_service_prefs"

@SuppressLint("StaticFieldLeak")
internal object MediaServicePrefs: SharedPreferencesBase(AppService.instance().context, PREF_NAME), OnAccountChange {
    private const val ANONYMOUS_PROFILE_NAME = "anonymous"
    private val mListeners = WeakHashSet<ProfileChangeListener>()
    private lateinit var mProfileName: String

    interface ProfileChangeListener {
        fun onProfileChanged()
    }

    init {
        val signInService = YouTubeSignInService.instance()
        setProfileName(signInService.selectedAccount)
        signInService.addOnAccountChange(this)
    }

    override fun onAccountChanged(account: Account?) {
        setProfileName(account)
        notifyListeners()
    }

    private fun notifyListeners() {
        mListeners.forEach { it.onProfileChanged() }
    }

    private fun setProfileName(account: Account?) {
        mProfileName = account?.name?.replace(" ", "_") ?: ANONYMOUS_PROFILE_NAME
    }

    fun addListener(listener: ProfileChangeListener) {
        mListeners.add(listener)
    }

    //fun getData(key: String): String? {
    //    return getString(getProfileDataKey(key), null)
    //}
    //
    //fun setData(key: String, data: String?) {
    //    putString(getProfileDataKey(key), data)
    //}

    fun getProfileData(key: String): String? {
        return getData(getProfileDataKey(key))
    }

    fun setProfileData(key: String, data: String?) {
        setData(getProfileDataKey(key), data)
    }

    private fun getProfileDataKey(dataKey: String) = "${mProfileName}_$dataKey"

    override fun getPrefsDir(): String = PREF_NAME
}