package com.prism.music

/**
 * The activity the manifest declares: [MainActivity] itself. Its launcher entries are activity-aliases, one per app
 * icon/brand ([com.prism.music.custom.CustomAppIconHelper]); the default keeps the name ".MainActivity". Open the app with this class, never with
 * `MainActivity::class` (that names the default alias, which is off while another icon is picked).
 */
class PrismActivity : MainActivity()
