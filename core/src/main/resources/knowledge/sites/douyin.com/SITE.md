---
name: douyin.com
display: Douyin
description: Products, price interface and lucky bags of Douyin web live broadcast room; mobile mall entrance
domains: ["douyin.com", "jinritemai.com"]
aliases: ["Douyin", "Douyin Mall", "Douyin e-commerce", "douyin", "douyinshop"]
apps: ["douyin"]
open: douyin.com
mode: desktop
---
## what is
A short video platform with both a mall and live streaming. Short video, shopping mall, and live broadcast are three different functions. The mobile phone corresponds to Douyin App, the web live broadcast is at `live.douyin.com`, and the e-commerce products and stores are at `jinritemai.com`.

## Pages and URLs
The web live broadcast room is under `live.douyin.com`.

## Function
- **Live broadcast room products**: Product data is returned through the interface, and the explanation card on the page is not always displayed.
  - A `promotions/pop` response appears when exchanging products; the complete product list is in the `promotions/page` response. Clicking "All Products" on the live broadcast room page will refresh it. Clicking on a single product card will leave the live broadcast room.
  - Each product has two id: `promotion_id` is the number of a certain listing in this field, and `product_id` is the product itself. The same item may be put on and off the shelves repeatedly.
  - The unit of the price field `min_price` is cents; the value is -1, 0 or the field is missing, which means that the price is not given, not 0 yuan. The same item may have different prices in pop and page responses.
  - The product link is subject to the jump address given in the response.
- **Live broadcast room lucky bag**: Login required.
  - The lucky bag widget is in the upper left corner of the player. It only displays a countdown without the word "lucky bag". The countdown is constantly redrawn and the widget's position will change. It needs to be positioned according to the page structure.
  - The lucky bag details interface is only requested once when entering the live broadcast room, and will not be sent again after refreshing the page; the appearance of the lucky bag and the lottery draw are pushed by the live broadcast room.
  - Whether the participation conditions have been met depends on the user's own status in the response. The `status` field that comes with the condition item does not indicate whether it is completed or not. The password for the password condition is in the response, and the original text shall prevail. Some conditions cost diamonds.
  - The lottery results are only displayed on the page at the moment the lottery is drawn and cannot be checked afterwards.

## Known phenomenon
- If the interface returns empty, it may be due to risk control, or it may not be caught yet. It does not mean that there are no products in the live broadcast room.
- The product serial number on the screen cannot be used alone to identify the product; when the screen is blurred or blocked, the serial number can easily be wrong.
