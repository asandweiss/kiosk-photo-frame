# Kiosk Photo Frame

A screensaver for [Kiosk Satellite](https://github.com/jxlarrea/kiosk-satellite) that shows a shared Google Photos album
the way a smart display does.

- A large clock with the date and the weather from Home Assistant
- A badge for the one thing about the house worth knowing, such as an open garage. Nothing shows when all is well
- When and where each photo was taken, who is in it, and what was going on
- Holidays by themselves, and the description of a photo when it has one in Google Photos
- Near copies are recognized by how they look, so two shots of one moment do not fill the screen or come up twice
- Vertical photos side by side, from the same day when there are any
- More photos from around today's date in past years
- Videos play among the photos, silently until you tap the speaker
- Tap the badge while the garage is open to close it, or while a door is unlocked to lock it, without leaving the photos
- In a dark room, only a large dim clock on black, and red or amber badges. The light sensor decides
- The cover, title and artist of what this display is playing, under the weather, only while music plays
- Photos and videos saved on the display, so it keeps going when the internet does not
- Photos follow your finger as you swipe left and right. Tap to go to the dashboard

Needs Kiosk Satellite 2026.12.34 or later.

## Set up

1. In Google Photos, open the album, choose **Share**, then **Create link**, and copy the link.
2. In Kiosk Satellite, open **Plugin Manager**, turn on **Enable Plugins**, choose **Add plugin** and paste this
   repository's address.
3. Turn on **Kiosk Photo Frame**, open it and paste the album link. Choose the weather entity, and a house status sensor if you have one.
4. In **Screensaver**, choose **Photos (Kiosk Photo Frame)** as the mode.

## House status

The badge shows the text of any one Home Assistant sensor, so Home Assistant decides what matters most. A template sensor
can do it:

```jinja
{% if is_state('cover.garage', 'open') %}alert|Garage open
{% elif is_state('alarm_control_panel.home', 'armed_night') %}good|Alarm on
{% else %}{% endif %}
```

With a **Door lock** chosen, a badge with the word "unlocked" in it, such as `warn|Kitchen door unlocked`, is a button.

`alert` is red, `warn` amber, `good` green and no word is gray.

## Names and events

Google shows the names of the people in a photo only to the album's owner, so the plugin cannot read them. It can take
them from a list you keep in Home Assistant instead, along with birthdays, trips and other events. Choose its sensor under
**Names and events list**. [Notes.java](src/kiosk/plugins/photoframe/Notes.java) describes the format. Without a list,
holidays and Google Photos descriptions still show.

## Good to know

- **The album link is a key.** Anyone who has it can see the album. It is stored only in the plugin's settings on your
  display. The list of photos, with the album's share key, and the saved photos are kept in the plugin's private storage.
  Removing the plugin deletes them.
- **What it contacts:** `photos.app.goo.gl`, `photos.google.com` and `lh3.googleusercontent.com`, and for videos Google's
  video servers under `googlevideo.com`. Every other address is refused.
- **Home Assistant is only read,** and only the entities you choose, with two exceptions: closing the garage door
  and locking the lock you picked, when someone taps Close or Lock. It cannot open or unlock them.
- **Permissions:** `screensaver` to draw, `host.read` for the screen state, the volume and those entities, `host.control`
  to close the screensaver when you tap and to set the volume when you turn a video's sound on, and `ha` for the garage door
  and the lock.
- **It is unofficial.** Google has no public way to read a shared album, so the plugin reads the album's web page as a
  browser would. If Google changes that page, saved photos keep showing but new ones stop until the plugin is updated.
- **Videos** play in 720p or less, are cut off after two minutes unless you change that or listen, and get the display's old
  volume back when they end. While music plays on the display, its volume is left alone.

## Build

`python3 tools/test.py` and `python3 tools/build.py`, with Python 3, JDK 17 or later and an Android SDK. Publishing a
GitHub release builds the plugin and attaches it.

## License

[Apache-2.0](LICENSE). See [NOTICE](NOTICE) for where the parts come from.
