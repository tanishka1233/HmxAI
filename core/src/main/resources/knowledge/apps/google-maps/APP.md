---
name: google-maps
display: Google Maps
packages: ["com.google.android.apps.maps"]
aliases: ["Google Maps", "Google Maps", "Google Maps", "maps", "Maps"]
sites: ["maps.google.com"]
open: Google Maps
description: Map navigation, route planning, location search and surrounding exploration
---
## what is
Google Maps is Google Maps and Navigation App, package name `com.google.android.apps.maps`. For website knowledge, see `maps.google.com`. Provides global map browsing, location search, multi-mode route planning and real-time voice navigation.

## interface
At the top is the global search box "Search here (Search here)", with a microphone and personal account avatar on the right. Below the search box are classified express capsules (catering, gas, convenience stores, coffee, hotels, etc.).
- **Basemap Main Control**: There are layer switching buttons (default, satellite, terrain, bus, real-time traffic conditions) in the upper right corner of the map, and there are compass and "locate to current location" sight icons in the middle and lower right part.
- **Bottom navigation**: Includes "Explore (Explore)" "Travel (Go)" "Saved (Saved)" "Contribution (Contribute)" "Latest (Updates)".
- **Place Information Drawer**: After clicking the landmark pin on the map or searching for the selected location, a half-screen details card slides out from the bottom to display the location name, comprehensive rating and total number of reviews, business status, category, route (Directions), start navigation (Start), call, save and share. Drag up to expand the detailed business schedule, official website address, menu, real-life photos of users, and crowd flow charts.
- **Route planning panel**: There are two input boxes at the top (the starting point is "your location" by default, and the end point is the target location), and below are transportation mode switching icons (driving, bus/subway, walking, online car hailing, and cycling). Each method lists the recommended route, estimated time, mileage and traffic color (green smooth, yellow slow, red congested).
- **Real-time navigation interface (Turn-by-turn Navigation)**: Click the green "Start (Start)" to enter the full-screen dark HUD navigation. The top shows the next turn arrow and distance, and the bottom shows the remaining time, estimated arrival time and mileage. There is a mute speaker, traffic search and red "Exit (X)" button on the right.

## Function
- **Anti-Stay Residual and Close Mask**:
  - When starting up, if you are staying in the large card of the last queried location or a certain route panel, the base map will be covered in a large area. You need to click on the upper left corner to return to "←" or click on the horizontal bar at the top of the half-screen card and pull it down to restore global search.
- **Location search and detailed reading**:
  - Type the business, building or complete address in the search bar, and click the target directly in the drop-down matching list.
  - When checking the business hours and phone number, you need to swipe up to expand the location details page and click the "Business Hours" drop-down arrow to view the specific opening hours from Monday to Sunday.
- **Multi-mode route comparison**:
  - Click the blue "Route (Directions)" button to enter the planning page, and click the bus, walking or driving icon according to the task requirements.
  - In bus mode, click on a specific plan to expand detailed transfer stations, bus times, walking directions and fare information.
- **Start and stop navigation**:
  - Click "Start (Start)" to enter real-time simulation or real machine guidance; if you only want to view route instructions without entering navigation, click "Steps and More (Steps)" to view the full text node.
  - **Exit navigation**: On the HUD interface, you must click the cross "X" in the lower left or lower right corner and confirm "Exit navigation". Do not perform other unrelated tasks directly in the navigation flow.

## Known phenomenon
- **Location permissions and GPS opening pop-ups**: When precise positioning is not authorized or the system GPS is turned off, the underlying system dialog box "To continue, please turn on device location information" often pops up. You need to click "OK" or "Allow when using the application".
- **Map push pins overlap and multiple targets**: Multiple red dot push pins will appear when searching for dense commercial areas. Click the bottom card and slide left or right to switch to different results one by one.
- **Offline Map Reminder**: In case of network fluctuations or when planning a long-distance route for the first time, you may be prompted to "Download an offline map". Click "Later" to skip it.
