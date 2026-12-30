package app.shixin.mail

import android.app.Application
import androidx.lifecycle.AndroidViewModel

/** Activity-scoped; owns only application-context storage and the last accepted disk baseline. */
internal class MailStartupViewModel(application: Application) : AndroidViewModel(application) {
    val stores = Accounts(application.applicationContext)
    val retained = MailStartupState()
}
