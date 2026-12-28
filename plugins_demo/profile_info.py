# NKgram plugin: profile info block known to the app.
PLUGIN_ID = "profile_info"
PLUGIN_NAME = "Profile Info"
PLUGIN_VERSION = "1.1"
PLUGIN_AUTHOR = "NKgram"
PLUGIN_DESCRIPTION = "Показывает в профиле ID, имя, username, телефон, Premium и общие чаты"


def _user_lines(user_id):
    lines = ["ID: " + str(user_id)]
    try:
        from org.telegram.messenger import MessagesController, UserConfig
        try:
            acc = int(UserConfig.selectedAccount)
        except Exception:
            acc = 0
        mc = MessagesController.getInstance(acc)
        user = mc.getUser(int(user_id))
        if user is not None:
            first = getattr(user, "first_name", None) or ""
            last = getattr(user, "last_name", None) or ""
            name = (str(first) + " " + str(last)).strip()
            if name:
                lines.append("Имя: " + name)
            username = getattr(user, "username", None)
            if username:
                lines.append("Username: @" + str(username))
            phone = getattr(user, "phone", None)
            if phone:
                lines.append("Телефон: +" + str(phone))
            flags = []
            if getattr(user, "bot", False):
                flags.append("бот")
            if getattr(user, "premium", False):
                flags.append("Telegram Premium")
            if getattr(user, "verified", False):
                flags.append("подтверждённый")
            if getattr(user, "scam", False):
                flags.append("скам")
            if getattr(user, "fake", False):
                flags.append("фейк")
            if flags:
                lines.append("Статус: " + ", ".join(flags))
        full = mc.getUserFull(int(user_id))
        if full is not None:
            common = getattr(full, "common_chats_count", 0) or 0
            if common:
                lines.append("Общих чатов: " + str(common))
            about = getattr(full, "about", None)
            if about and len(str(about)) > 0:
                # Bio is already rendered by the profile itself — don't duplicate it.
                pass
            birthday = getattr(full, "birthday", None)
            if birthday is not None:
                try:
                    lines.append("День рождения: %02d.%02d" % (int(birthday.day), int(birthday.month)))
                except Exception:
                    pass
    except Exception as e:
        nk.log("profile_info interop error:", e)
    try:
        if nk.self_user_id() == int(user_id):
            lines.append("Устройство: " + nk.device_model())
    except Exception:
        pass
    return lines


def profile_provider(user_id):
    return _user_lines(user_id)


def on_load():
    try:
        nk.set_profile_provider(profile_provider)
    except Exception as e:
        nk.log("profile_info load error:", e)
