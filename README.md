# Hand Brick Breaker

A replica of the classic **BlackBerry Brick Breaker** for Android and your web browser, with all 34 original level layouts, and a new way to play: **steer the paddle by moving your hand in front of the camera.**

## [▶ Play in your browser](https://blackberry-brickbreaker-web.vercel.app/)

For laptops and PCs. Play with the mouse, the arrow keys or your hand in front of the webcam. Works best in Chrome or Edge.

## [⬇ Download the APK](https://raw.githubusercontent.com/Skream18/blackberry-brickbreaker/main/BrickBreaker.apk)

For phones. Needs Android 7.0 or newer. About 45 MB.

## Screenshots

| Main page | Level 11 | Level 16 | Level 26 |
|---|---|---|---|
| ![Main page](docs/menu.png) | ![Level 11](docs/level_11.png) | ![Level 16](docs/level_16.png) | ![Level 26](docs/level_26.png) |

## Install on Android

1. Open the download link on your Android phone.
2. Open the downloaded file. If Android asks, allow your browser to install apps.
3. Tap **Install**, then play.

Chrome may warn that this type of file can be harmful, which is normal for apps that don't come from the Play Store. Choose **Download anyway**.

## How a game works

You start with 3 lives and play through the levels in order. **Continue** takes you back to where you left off. If you lose all 3 lives, the game is over: your score goes into the high scores, and a new game starts again from level 1 with 0 points. **Practice** lets you play any level on its own without touching your main game.

## Like the original

- All 34 level layouts, brick for brick, with capsules in the same places
- Red bricks that take 1 to 4 hits and crack a little more with each one
- Metal bricks that only the Gun can break
- All 10 power-ups
- The same points: 10 per ball hit, 5 per laser beam, 50 per gun hit and 50 per capsule
- Bricks that start coming down after 50 paddle hits, one row every 4 seconds
- Endless play: after level 34 the levels start again with a faster ball

## What's new

- **Hand control:** move your hand to steer, pinch to launch the ball or fire
- **Front or back camera** on the phone: flip between them at any time
- **Animated guide** that teaches the hand controls in two steps
- **Touch control**, which is the default
- **Continue** your main game where you left off, or start a new one
- **Practice** any level without touching your main game
- **Timer**, and your best time for every level
- **Top 10 high scores**
- **Sound effects**, which you can turn off
- A main page that plays itself

## Controls

| | Touch | Hand |
|---|---|---|
| Move the paddle | Slide your finger | Move your hand left and right |
| Launch the ball | Drag to aim and lift, or tap | Move to aim, then pinch |
| Fire the Gun | Tap | Pinch |
| Fire the Laser | Hold | Pinch and hold |

On a laptop: move the mouse or use the arrow keys, click or press Space to launch and fire, P or Esc to pause, F for full screen.

Hand control works best in good light, with your whole hand in view.

## Power-ups

| Capsule | What it does | Chance |
|---|---|---|
| Long | Widens the paddle | 14% |
| Catch | Holds the ball on the paddle until you launch it | 14% |
| Slow | Slows the ball and stops the wall from coming down for 20 seconds | 13% |
| Wrap | Lets the paddle pass through the edges of the screen | 12% |
| Flip | Reverses the paddle until you catch another capsule (except Wrap) | 12% |
| Laser | Unlimited lasers for red bricks | 10% |
| Bomb | The next brick hit explodes and damages the bricks around it | 9% |
| Multi | Four balls at once | 8% |
| Gun | Three bullets that break any brick, even metal | 5% |
| Life | One extra life | 3% |

## Privacy

Hand tracking runs entirely on your device. The app has no internet permission, so camera pictures can't leave it, and it never saves them. In the browser version the hand tracking also runs on your own computer, and no pictures are sent anywhere. The camera is only used when you choose hand control.

## Build it yourself

You need JDK 21 and the Android SDK (platform 37). Opening the folder in Android Studio is the easiest way. From the command line, set `ANDROID_HOME` to your SDK folder and run:

```
./gradlew testDebugUnitTest assembleDebug
```

The APK ends up in `app/build/outputs/apk/debug/app-debug.apk`.

To try the browser version on your computer, install [Node.js](https://nodejs.org), run `node web/serve.mjs` and open http://localhost:8080.

The Android app is written in Java and the browser version in JavaScript. Both use the same rules, so a change to one belongs in the other too. Hand tracking uses [MediaPipe Hand Landmarker](https://ai.google.dev/edge/mediapipe/solutions/vision/hand_landmarker) with CameraX.

| Folder | Contents |
|---|---|
| `app/` | The Android game and its tests |
| `web/` | The browser game and its tests |
| `art/` | Source pictures |
| `tools/` | Python scripts that made the levels, artwork and sounds |

## Disclaimer

This is an unofficial fan project. It is not made, endorsed by or connected to BlackBerry Limited. BlackBerry and related names belong to their owners.
