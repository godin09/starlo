# Future phone-managed driver profiles

This is a proposal. Current appearance preferences are shared on the cluster.

1. Add Profiles to the phone app. Allow create, rename, duplicate, preview, select and delete while parked. Start with Guest and a local profile. Assign a random ID independent of phone name and Bluetooth address. Allow multiple drivers on a phone without adding a second active phone.
2. Limit version one to display name, existing mode IDs, star colour and reduced motion. Keep a local encrypted store backed by Android Keystore and protected Pi user storage. Exclude API keys, link codes, contacts, recordings, transcripts, destinations and permissions. Never switch on wake, change audio routing or execute vehicle commands through a profile.
3. Use the existing authorized selected phone link. Negotiate profile support first. Older releases continue with local settings. Require explicit parked dashboard approval for a new profile. If parked status cannot be established defer changes.
4. Send bounded messages with a request ID, schema version and expected revision. Example request

    {"type":"profile.apply","v":1,"id":"bb3b7aca-1693-4246-81cf-66a2326ea367","request":"4b7f","baseRevision":3,"name":"Driver","mode":"starlo","skin":"gold","reducedMotion":true}

5. Validate ownership, size, name length and allowlisted settings. Apply atomically, persist, then acknowledge the request with the new revision and applied values. Deduplicate retries. On conflict show the current revision and ask before replacing it. On reconnect read current state first. Keep Guest available for failed validation or missing owners. Clear private views on disconnect.
6. Test interrupted writes, duplicate messages, two drivers sharing one phone, another phone trying to apply a profile, deletion, migration, reboot, old app compatibility and accessibility. Verify that calls, media, navigation and wake permissions are unchanged before enabling by default.
