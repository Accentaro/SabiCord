/**
 * Phoenix's icon for a Discord asset name such as `StarIcon` (Valenced's `getAssetIdByName`), or for a Phoenix name
 * such as `star`. Names Phoenix has no icon for show nothing.
 */
export function getAssetByName(name: string): string {
	if (/^(res|https|data):/.test(name)) return name
	const snake = name
		.replace(/Icon$/, '')
		.replace(/([a-z0-9])([A-Z])/g, '$1_$2')
		.replace(/([A-Z])([A-Z][a-z])/g, '$1_$2')
		.toLowerCase()
		.replace(/-/g, '_')
	return `res://ic_mana_${snake}`
}
