# NKgram demo design plugin: enables Liquid Glass and adjusts geometry.
PLUGIN_ID = "liquid_design"
PLUGIN_NAME = "Liquid Design"
PLUGIN_VERSION = "1.0"
PLUGIN_AUTHOR = "NKgram"
PLUGIN_DESCRIPTION = "Включает Liquid Glass и меняет скругления карточек"


def on_load():
    try:
        nk.set_main("nkgram_material3", True)
        nk.set_main("nkgram_liquid_glass_everywhere", True)
        nk.set_main("nkgram_glass", True)
        nk.set_main("nkgram_card_radius", 22)
        nk.set_main("nkgram_pill_radius", 26)
        nk.reload_config()
        nk.toast("Liquid Design applied")
    except Exception as e:
        nk.log("liquid_design error:", e)
