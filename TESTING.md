# RC6.1 · Netflix catalog link test

RC6 physical feedback on the Wi-Fi Samsung UN55NU7100: the phone reported sending requests but all four available launch methods left Netflix unchanged, including with Netflix already open. Native text injection into Netflix Search also had no effect. Those results do not establish why Netflix ignored the requests.

RC6.1 defaults to a different catalog-link payload, based on the reported title-launch behavior of a 2021 Samsung Frame in [couch-tv](https://github.com/Seagey/couch-tv/blob/main/docs/SAMSUNG.md). It sends a single DIAL launch request to the paired TV. The TV can acknowledge transport without opening a title; the phone never contacts the Netflix catalog endpoint. This format has not been verified on the 2018 TV.

Install **UniversalRemote-0.1.0-rc6.1.apk** alongside the paired copy and approve RC6.1 on the TV. With Netflix on an existing profile, tap **Shows**, say **“Play Wednesday on Netflix”**, and confirm **Play on TV**. Watch for a title card or playback. If it reaches a title card, use OK if needed. If the screen stays unchanged, report that once; no need to retest the four RC6 methods. The RC6.1 method is labelled **Netflix catalog link** under Launch method.

If Netflix ignores this request too, the next experiment should inspect the TV's search interface and drive validated remote-navigation steps, rather than continuously vary link formats. Still need actual TV evidence for any such workflow.

<details><summary>Earlier RC6 testing guide</summary>

# RC6 · Try a show

Install **UniversalRemote-0.1.0-rc6.apk** from the verified Android build. Keep the paired copy. The side-by-side test package has a new signature and needs separate TV approval. Use the older remote to approve it if needed.

1. **With Netflix already on your profile**, tap **Shows** on the bottom bar. Allow the mic and say **“Play Stranger Things on Netflix.”** Confirm **Play on TV** once on trusted home Wi-Fi. Watch what the TV does. The phone can only confirm sending the request.
2. **Try another show** with “Play Wednesday.” An unambiguous match should go straight to the TV. “Find The Office” should offer years without sending anything.
3. **From the TV home screen**, ask for the first show again. If Netflix asks who is watching, use the arrows and OK, then **Send again** if needed. Check whether Netflix resumes or opens the title page.

If the mic is unavailable, hold **Shows** to type. If speaking and typing reach the same title but neither starts playback, try **Try another method** on that same screen. No reinstall needed.

| Method | What it requests |
| --- | --- |
| Play directly | A Netflix watch link over local Wi-Fi |
| Older Samsung TVs | A numeric title ID over local Wi-Fi |
| Open title page | A Netflix details link over local Wi-Fi |
| Paired connection | A watch link over the encrypted Samsung connection |

The next send saves your method for this TV. In **Shows → Launch method**, choose **Ask before playing again** to reset it. Direct methods vary by firmware and Netflix version. If none works, **Search on TV** can send the name once you have opened a search field. Some apps ignore TV text input.

**Useful feedback** is the exact phrase, the method that worked, and where the TV landed (profile picker, Netflix home, title page, playback or no change). No accounts, PINs, network addresses or repeated power tests needed.


</details>
