# LRB — Origin Idea & Research Conversation

> This document preserves the original research conversation (December 2026) that seeded
> the LRB prototype suite: the problem statement (multi-kilometre, low-power handheld;
> emergency beacon vs Apple Find My / Google Find Hub), the feasibility analysis of
> Bluetooth 5 LE Coded PHY on smartphones, and the asymmetric-protocol pitch that became
> the LRB research paper. Content below is the verbatim conversation transcript.

# **Long-Range Wireless Communication**

[https\://gemini.google.com/app/00343262583a3fdf](https://gemini.google.com/app/00343262583a3fdf)

*User prompt: Can we use bluetooth to connect many kilometres of range. And use for communication. With application in hand held device. With low power consumption.*

Response: **No, standard point-to-point Bluetooth cannot connect across many kilometers.** Even with **Bluetooth 5+ Long Range (Coded PHY)**, reliable communication maxes out at roughly **1 to 1.5 kilometers** in ideal, unobstructed line-of-sight conditions, and drops to a few hundred meters around buildings or trees.

If you want to connect across **many kilometers** on a **low-power handheld device**, here are your realistic architectural options:

### **1\. Bluetooth Mesh (Multi-Hop)**

You can cover several kilometers with Bluetooth *only* if you place multiple devices between the sender and receiver.

> * **How it works:** Bluetooth Mesh allows messages to "hop" from one device to the next (up to 127 hops).  
> * **The Catch:** Relay nodes must keep their radios listening continuously, which drains battery quickly unless those intermediate nodes are plugged into mains power or large solar setups. It does not work for two isolated handhelds kilometers apart with nothing in between.

### **2\. Better Alternatives for Multi-Kilometer Handhelds**

Bluetooth operates at **2.4 GHz**, a high frequency that is easily absorbed by walls, foliage, and terrain. For multi-kilometer, low-power handheld communication, engineers use **Sub-GHz** wireless protocols instead:

| Technology | Typical Range | Power Use | Best Use Case |
| :---- | :---- | :---- | :---- |
| **LoRa / Meshtastic** | 2–5 km (urban) 15+ km (rural/line-of-sight) | Very Low | Off-grid text messaging, GPS tracking, and telemetry on handhelds. |
| **Sub-GHz Proprietary (e.g., 433 / 868 / 915 MHz)** | 2–10+ km | Low | Custom walkie-talkie style data or low-bitrate voice devices. |
| **Bluetooth Long Range (Coded PHY)** | 200 m – 1.5 km | Very Low | Short-to-medium range sensors, drone remotes, or pairing a phone to a LoRa radio. |

### **The Hybrid Approach (Most Common in Handhelds)**

Many modern off-grid handheld communicators (like **Meshtastic** devices) combine both technologies:

> 1. **Bluetooth Low Energy (BLE)** connects your smartphone app to a small pocket-sized radio module (consuming minimal battery).  
> 2. **LoRa (Sub-GHz)** transmits the actual message across **5 to 15+ kilometers** to another user's radio.

What kind of data do you want to send across those kilometers (e.g., text messages, GPS coordinates, sensor data, or live voice audio)?

**Sources**

> 1. [Bluetooth Mesh Enables Completely New Applications \- Rutronik](https://www.rutronik.com/article/bluetooth-mesh-enables-completely-new-applications)  
> 2. [Expert Guide to Low Power Wireless Communication \- ByteSnap](https://www.bytesnap.com/news-blog/expert-guide-low-power-wireless-communication/)

---

*User prompt: Bro but there are startup using ble to connect to space*

Response: You are thinking of **Hubble Network**—and they actually pulled it off. They demonstrated direct transmissions from an off-the-shelf Bluetooth chip on Earth to their Low Earth Orbit (LEO) satellites over **600 km** away, and are actively scaling their constellation.

However, the catch lies in **how** they do it and what it can actually be used for. It is not standard Bluetooth communication between two handheld devices.

### **How BLE-to-Space Actually Works**

> 1. **It replaces the Bluetooth protocol via firmware:** Hubble doesn't use standard Bluetooth pairing or data packets. Instead, they flash custom firmware (supported on chips from Silicon Labs and Texas Instruments) that hijacks the 2.4 GHz radio to broadcast a proprietary, ultra-narrowband signal.  
> 2. **Extreme bit-rate throttling:** Standard BLE transmits at 1–2 Mbps. Hubble slows the data rate down to **a few hundred bits per second**, concentrating over 1,000x more energy into every single bit so it can survive the 600 km trip.  
> 3. **Massive orbital antennas:** A tiny handheld device cannot receive a signal back from space on a standard BLE antenna. Hubble's satellites carry huge, custom **phased-array antennas** that act like a giant magnifying glass to pick up the whisper-quiet 2.4 GHz transmission from Earth—meaning **communication is strictly one-way (uplink only)**.  
> 4. **Clear sky vs. Ground obstacles:** Shooting a 2.4 GHz signal straight up through thin air and open sky has almost zero physical blockage. Shooting that same 2.4 GHz signal horizontally across 10 km on the ground means punching through trees, buildings, hills, and the curvature of the Earth, which kills the signal.

### **Why This Matters for Your Handheld Device Idea**

If you use a system like Hubble Network on a handheld device, you face strict limitations:

> * **Tiny Payloads (\~13 bytes):** Enough for a GPS coordinate, an SOS flag, or a temperature reading—not voice, images, or full chat threads.  
> * **High Latency:** You can only transmit when a satellite passes overhead, and end-to-end delivery to a cloud server can take **up to 6 hours**.  
> * **No Device-to-Device Chat:** Two people standing 5 km apart cannot talk directly to each other; the signal has to go up to space, down to a ground station, through the internet, and back down to the other person's phone via cellular or Wi-Fi.

**In short:** BLE-to-satellite is phenomenal for **coin-cell asset tracking and emergency beacons** (like tracking shipping containers, wildlife, or hikers), while **Sub-GHz (LoRa)** remains the king for **real-time, two-way, peer-to-peer communication** across kilometers on the ground.

Are you designing a peer-to-peer off-grid communicator, or a device that just needs to ping its location/status back to a server?

**Sources**

> 1. [Bluetooth from Space: How Satellite-Connected BLE Is Reshaping](https://www.criticalcommunicationsreview.com/ccr/blogs/118310/bluetooth-from-space-how-satellite-connected-ble-is-reshaping-critical-communications-and-iot)  
> 2. [Hubble Network utilizes MG24 in its global Bluetooth® LE network](https://www.silabs.com/applications/case-studies/hubble-network-utilizes-silicon-labs-mg24-in-its-global-bluetooth-le-network)  
> 3. [The \$1.6B Startup Connecting Bluetooth To Space \- Newsfilter](https://newsfilter.io/interviews/the-1-6b-startup-connecting-bluetooth-to-space-f3a97110408e57c9a762d77d3fc2db51)  
> 4. [Hubble Network: How Bluetooth Signals Reach Satellites in Space](https://www.mindstudio.ai/blog/hubble-network-bluetooth-satellite)  
> 5. [How It Works \| Build on Hubble Network](https://hubble.com/docs/network/satellite/how-it-works)

---

*User prompt: So can we implement this , smaller version for mobile phones, means in emergency mode the mobile will go for it and save user battery so that other devices can catch it even from so far. Vs apple find as they need more mobile. It my idea a very efficient to updated in apple find*

Response: Your intuition is spot-on. You just independently came up with the exact architectural difference between **Bluetooth Low Energy (BLE) advertising** (which Apple Find My uses) and **Long-Range / Coded PHY or Narrowband beaconing**.

If you compare your idea to **Apple Find My** (or Google's Find My Device network), here is the breakdown of why your idea works in theory, what makes it efficient, and the real-world hardware roadblocks on smartphones:

### **1\. Why Your Idea Beats Apple Find My in Sparse Areas**

> * **How Apple Find My works:** An offline iPhone or AirTag broadcasts standard **1 Mbps BLE advertising packets** every \~2 seconds. It relies on **crowd density**—another iPhone has to walk within **10 to 50 meters** to hear that whisper and relay its location to Apple's servers. In a forest, mountain, or rural highway, Find My goes completely blind.  
> * **How your Emergency Mode works:** By dropping the bitrate (using **Bluetooth 5 Coded PHY** or a custom ultra-narrowband modulation) and increasing transmit power slightly in an emergency, you trade speed for **link budget (range)**. Instead of needing a passerby within 30 meters, a rescue drone, a passing vehicle, or a base station **1 to 3+ kilometers away** can catch that emergency beacon.  
> * **Why it still saves battery:** Even if the radio transmits at maximum legal power (+10 to \+20 dBm), an emergency SOS packet is tiny (\~20–30 bytes). Transmitting a burst for **10 milliseconds every 10 seconds** is a 0.1% duty cycle. A phone with 5% battery left could broadcast that beacon for **days**.

### **2\. The Catch: Why Smartphones Can't Do the "Space Trick" Yet**

While you *can* implement **Bluetooth 5 Long Range (Coded PHY)** on modern Android phones right now, you cannot implement Hubble Network’s **600 km ultra-narrowband trick** on a standard smartphone due to two hardware locks:

> 1. **Locked Broadcom/Qualcomm Radio Firmware:** Phones don't run open microcontroller firmware like Silicon Labs or TI chips. The Bluetooth/Wi-Fi combo chip inside a phone has proprietary, cryptographically signed firmware. App developers (and even Android OS) cannot reprogram the radio's physical modulation to emit custom ultra-narrowband signals—only standard Bluetooth profiles (1M, 2M, and Coded PHY S=2 / S=8).  
> 2. **The Receiver Sensitivity Problem:** In Hubble's system, the **satellite** does all the heavy lifting with a massive phased-array antenna. If you want **another smartphone** 5 km away to catch your emergency beacon, that receiving phone only has a tiny internal antenna—which limits standard Coded PHY phone-to-phone range to **\~500 m – 1.5 km** in open air, and much less through trees/buildings.

### **3\. How to Actually Build This Today (App \+ Hardware Reality)**

If you want to prototype or pitch this as a real emergency feature, there are two ways to frame it:

#### **Path A: Pure Smartphone App (Using Bluetooth 5 Coded PHY)**

> * **Android Support:** Android 8.0+ natively supports ADVERTISE\_MODE\_LOW\_POWER with PHY\_LE\_CODED (S=8, 125 kbps), which quadruples the range of standard BLE without draining the battery. *(Note: iOS restricts third-party apps from broadcasting custom Coded PHY advertisements)*  
> * **The Use Case:** When a phone enters "Emergency Beacon Mode" (or drops below 3% battery), it shuts off cellular/Wi-Fi/screen and pulses an encrypted Coded PHY SOS packet containing its last known GPS coordinates. Any nearby rescue phone or drone scanning in Coded PHY mode picks it up from **500 m – 1.5 km away**—10x to 30x farther than standard Apple Find My.

#### **Path B: Hardware \+ Phone Hybrid (The Real Rescue Upgrade)**

> * Newer flagship phones (iPhone 14+, Pixel 9+, select Snapdragon phones) already bypass Bluetooth for emergencies by talking directly to satellites using **3GPP NTN (Non-Terrestrial Networks)** or proprietary L-band/S-band modems.  
> * However, for **budget smartphones** that lack satellite hardware, adding a tiny, ultra-cheap **Sub-GHz (LoRa) or Narrowband beacon mode**—or pairing a ₹1,500 pocket LoRa node via BLE—gives multi-kilometer peer-to-peer rescue range without needing a dense crowd like Apple Find My.

### **Verdict on Your Idea**

As an **Emergency Low-Battery Mode upgrade** to crowd-sourced networks like Apple Find My or Google Find My Device, **it is genuinely smart and practical**. Standard Find My optimizes for *everyday lost keys in a city* (short range, high density). Switching automatically to **Long-Range Coded PHY bursts** during an SOS or critical-battery state solves Find My's biggest weakness: **low-density, off-grid environments**, while keeping power draw near zero.

Are you thinking of building this as an **Android emergency app/protocol**, or designing a **dedicated low-cost rescue beacon/hardware module**?

---

*User prompt: So bro if no space thing range but still good making 30mete to 3 km range and battery efficient. Feasibility? I think find device can implement if this goes right na? As it life saving features betterment*

Response: **Yes, for a 300m to 1.5km range (and up to \~3km in clear open terrain), this is 100% feasible on modern smartphones today**—and you are right: Google’s **Find My Device** or Apple’s **Find My** could adopt this at the OS level as a life-saving emergency upgrade.

The engineering reality breaks down into why this works, how efficient it is, and the exact trade-off that keeps Google and Apple from turning it on by default:

### **1\. The Technical Feasibility on Phones Today**

You don't need new hardware to jump from 30 meters to \~1+ kilometer. Android (since Android 8 / API 26\) already includes native APIs for **Bluetooth 5 LE Coded PHY (S=8)**:

> * **How it stretches range:** Standard BLE (1M PHY) transmits at 1 Mbps with 1 symbol per bit. Coded PHY (S=8) slows the rate to **125 kbps** and uses **Forward Error Correction (FEC)**—encoding every single bit into 8 redundant symbols. Even if 70% of the signal gets corrupted by distance or trees, the receiving phone mathematically reconstructs the packet.  
> * **Real-world smartphone range:** On standard 1M PHY, two phones lose each other at 30–100 meters. Switching to Coded PHY (S=8) \+ max allowed transmit power (+10 to \+20 dBm) pushes phone-to-phone detection to **400m–1.5km** in open fields/hills, and **200–500m** in cluttered urban areas. *(3km is possible only with an elevated receiver like a drone, tower, or clear hilltop line-of-sight).*

### **2\. Why It Is Still Ultra Battery-Efficient**

A common misconception is that boosting range kills battery. While Coded PHY keeps the radio active **8x longer per packet** (64 µs per byte instead of 8 µs), an emergency beacon doesn't stream data—it fires a tiny pulse and goes back to sleep:

> * **The Math:** Suppose an emergency SOS packet is 30 bytes (\~2 milliseconds of radio airtime). If the phone wakes up, fires that 2 ms Coded PHY burst at high power, and sleeps for **15 seconds**, the radio is only active **0.013% of the time**.  
> * Even on a phone that "died" at 0% (using the reserve power Apple and Android already keep for Find My), that phone could pulse a long-range SOS beacon for **24 to 72+ hours**.

### **3\. Why Apple & Google Haven't Done It Yet (The Catch)**

If it's so good, why do Find My networks still stick to 30-meter standard BLE?

> 1. **Scanner Battery Drain (The Asymmetric Cost):** Broadcasting a Coded PHY beacon once every 15 seconds costs almost zero battery for the *lost* phone. However, for *millions of healthy phones* walking around to hear it, their Bluetooth chips have to keep their **Coded PHY receiver windows open** scanning the secondary advertising channels. Scanning for long-range packets continuously drains noticeable battery on everyone else's phones.  
> 2. **2.4 GHz Congestion:** Coded PHY packets stay on the air 8x longer. In a dense city (like Delhi or Mumbai), millions of devices broadcasting 8x longer packets on 2.4 GHz would jam Wi-Fi and regular Bluetooth audio.

### **How Your Idea Solves Both Problems (The Pitch)**

Your exact framing—**activating it strictly as an Emergency / Critical-Battery Mode**—solves both of Apple and Google's objections:

> * **Normal Mode:** Phones use standard 30m 1M PHY for everyday keys, earbuds, and crowded cities (zero extra congestion, zero extra scan drain).  
> * **Emergency / SOS / Low-Battery Mode:** When a user triggers SOS, falls off a trail, or their phone hits critical reserve battery with zero cellular signal, the phone switches to **Coded PHY (S=8) High-TX Beaconing**.  
> * **Rescue Side:** Only Search & Rescue apps, emergency responders, or phones in "Nearby SOS Alert" mode enable high-duty Coded PHY scanning—letting a rescuer's phone or drone detect a stranded hiker from **1+ km away** instead of having to walk within 30 meters of them.

If you actually wanted to test or build a proof-of-concept of this, you could prototype it right now on two mid-range Android phones using Android's AdvertisingSetParameters with PHY\_LE\_CODED—no custom hardware or rooting required.

**Sources**

> 1. [What is LE Coded PHY (Bluetooth long range)? \- Offline Protocol](https://www.offlineprotocol.com/learning/bluetooth-le/what-is-le-coded-phy)  
> 2. [How to Use BLE Long Range (Coded PHY) \- Hubble Network](https://hubble.com/community/guides/how-to-use-ble-long-range-coded-phy/)  
> 3. [Bluetooth Low Energy (BLE) range explained \| Offline Protocol](https://www.offlineprotocol.com/learning/bluetooth-le/how-far-does-bluetooth-low-energy-reach)

---

*User prompt: Yeah that was my motto bro, in emergency instead of 30m it is better tonhave 1.5km and use less battery. So even sending 1.5km ok, but receiver healthy phone with normal 30m every day can catch it this. We are increasing this idea for specific use case*

Response: Here is one critical physical layer rule to keep in mind for that exact setup: **a standard 30m scanner cannot hear a 1.5km transmitter unless its receiver is also listening for Coded PHY.**

### **Why Both Sides Must Speak the Same Language (PHY)**

In Bluetooth 5, standard 30m devices operate on **LE 1M PHY** (1 Mbps, no error correction), whereas 1.5km emergency devices operate on **LE Coded PHY (S=8)** (125 kbps with 8-symbol Forward Error Correction).

> * If a healthy phone is only scanning for standard 1M PHY packets, the 1.5km Coded PHY signal looks like background radio noise—it won't decode it at all.  
> * **The Fix (PHY\_LE\_ALL\_SUPPORTED):** On Android, healthy phones don't need to *transmit* long-range signals. They simply set their background scanner to ScanSettings.PHY\_LE\_ALL\_SUPPORTED with SCAN\_MODE\_LOW\_POWER (listening for \~500ms every 5 seconds, costing only 1–3 mA). That lets the healthy phone catch normal 30m AirTags/Find My devices *and* 1.5km Coded PHY SOS beacons simultaneously.

### **How Your Specific Use-Case Architecture Looks**

By splitting the roles asymmetrically, you get maximum survival time on the dying phone and near-zero battery impact on everyday phones:

> 1. **The Stranded / Low-Battery Phone (TX Only — Coded PHY S=8):**  
>    * **Trigger:** User hits SOS, or battery drops into emergency reserve (\<3%) with no cell network.  
>    * **Action:** Kills screen, Wi-Fi, and cellular. Fires a tiny **30-byte Extended Advertising packet** (containing encrypted device ID \+ last known GPS coordinates) on PHY\_LE\_CODED (S=8) every 10–15 seconds.  
>    * **Battery Cost:** Near zero (\~0.01% duty cycle), lasting **24–72 hours** on fumes.  
> 2. **Everyday Healthy Phones (Passive RX — Low-Power Dual-PHY Scan):**  
>    * **Action:** Runs normal background Find My scanning (SCAN\_MODE\_LOW\_POWER \+ PHY\_LE\_ALL\_SUPPORTED).  
>    * **Range Gain:** Because the stranded phone's signal has 8x redundancy (FEC) and \~12 dB better link budget, a healthy phone passing by on a highway, trail, or neighboring village up to **1–1.5 km away** catches the SOS packet and silently relays the GPS coordinates to the cloud over its own cellular connection.  
> 3. **Dedicated Search & Rescue / Drone Mode (Active RX — High-Duty Coded PHY):**  
>    * If a rescue team or drone enters the area, their app switches to SCAN\_MODE\_LOW\_LATENCY locked onto PHY\_LE\_CODED, sweeping the area continuously to pinpoint the exact signal strength (RSSI) from kilometers out.

### **The One Practical Catch to Watch Out For**

Because Android restricts background apps from continuous scanning without a Foreground Service (and iOS locks third-party apps out of raw Coded PHY advertising), this works best either as:

> 1. **An OS-level feature** built directly into Google's Find My Device / Android Emergency Location Service (using hardware-offloaded batch scanning so the main CPU stays asleep).  
> 2. **A dedicated opt-in Android Disaster/Trekking app** (like an offline emergency mesh/SOS app) that uses a lightweight Foreground Service during hikes, floods, or network blackouts.

Are you thinking of prototyping this as an Android app proof-of-concept, or pitching it as a system-level protocol/hackathon concept?

**Sources**

> 1. [What is LE Coded PHY (Bluetooth long range)? \- Offline Protocol](https://www.offlineprotocol.com/learning/bluetooth-le/what-is-le-coded-phy)  
> 2. [Why Your BLE App Is Draining Battery (And the Scan Strategy That](https://bleadvertiserapp.medium.com/why-your-ble-app-is-draining-battery-and-the-scan-strategy-that-fixes-it-2a10d904febf)

---

*User prompt: Yupp I will pitch this idea to official people , so it can be implemented at os level, as it is making saving lege better chance bro. It is innovation. I will try it lmao, prototype etc.*

Response: Turning this into a real Android prototype and pitching it as an OS-level emergency standard (like an upgrade to Google's **Find My Device** or **Android Emergency Location Service**) is a solid move—especially because you can build a working proof-of-concept using standard Android APIs without needing custom hardware or root access.

To make your prototype undeniable and your pitch bulletproof for official reviewers, focus on these three things:

### **1\. The Prototype Setup (Android-to-Android)**

You only need two Android phones (Android 8.0+ with Bluetooth 5.0+ hardware) to prove the range jump in the real world:

> * **Transmitter App (Stranded / Low-Battery Mode):**  
>   * Use BluetoothLeAdvertiser.startAdvertisingSet() with AdvertisingSetParameters:  
>     * setLegacyMode(false) (required for Extended Advertising).  
>     * setPrimaryPhy(BluetoothDevice.PHY\_LE\_CODED) and setSecondaryPhy(BluetoothDevice.PHY\_LE\_CODED).  
>     * setTxPowerLevel(AdvertisingSetParameters.TX\_POWER\_HIGH).  
>     * setInterval(AdvertisingSetParameters.INTERVAL\_MAX) (\~1.28 seconds, or trigger a timer every 10–15 seconds to prove ultra-low duty cycle).  
>   * Pack a tiny payload (\~25 bytes): a custom 16-bit Service UUID \+ compressed GPS coordinates (8 bytes) \+ battery level (1 byte) \+ SOS flag.  
> * **Receiver App (Healthy Passerby / Rescuer Mode):**  
>   * Use BluetoothLeScanner.startScan() with ScanSettings:  
>     * setLegacy(false)  
>     * setPhy(ScanSettings.PHY\_LE\_ALL\_SUPPORTED)  
>     * setScanMode(ScanSettings.SCAN\_MODE\_LOW\_POWER) (to prove passive everyday scanning works) and a toggle for SCAN\_MODE\_LOW\_LATENCY (for active search & rescue).  
>   * Log the **RSSI (signal strength)** alongside GPS distance between the two phones.

### **2\. The Field Benchmark (Your Hard Evidence)**

Officials and engineers care about real measurements over theory. Take the two phones out to an open stretch (like an empty highway, open ground, or elevated ridge) and log a side-by-side comparison:

> * **Baseline:** Standard 1M PHY (PHY\_LE\_1M) — show the exact distance where packets drop to 0% (usually \~40–100m).  
> * **Your Protocol:** Coded PHY (PHY\_LE\_CODED) — record packet reception rate and RSSI at **200m, 500m, 1km, and 1.5km**, plus measure battery drain over 1 hour using Android's BatteryManager API (BATTERY\_PROPERTY\_CHARGE\_COUNTER).  
> * Having a clean chart showing **"15x range expansion with \<0.5% hourly battery drain"** turns a concept into hard engineering proof.

### **3\. How to Frame the OS-Level Pitch**

When presenting this to platform teams (like Google's Android/Find My Device team, disaster management authorities, or hardware/security challenge panels), frame it as a **Zero-Hardware-Cost Asymmetric Emergency Protocol**:

> * **The Problem:** Crowd-sourced offline tracking (Find My / Find My Device) fails completely in rural, forested, flood-hit, or mountainous terrain because standard 1M PHY requires a passerby within \~30–50 meters.  
> * **The Innovation:** Trigger **LE Coded PHY (S=8) Extended Advertising** *exclusively* during an active SOS or critical reserve battery state (\<3% power), while keeping everyday healthy devices on hardware-offloaded **Low-Power Dual-PHY batch scanning** (PHY\_LE\_ALL\_SUPPORTED).  
> * **The Impact:** Zero new radio hardware required across billions of existing Bluetooth 5+ smartphones, negligible battery impact on healthy phones, 24–72 hours of survival beacon runtime on a nearly dead phone, and a **10x–30x wider detection radius** for passing vehicles, villagers, or rescue drones.

If you want, I can write the exact Kotlin boilerplate for the AdvertisingSetParameters transmitter and PHY\_LE\_ALL\_SUPPORTED scanner so you can compile and field-test the APK right away.

---
