import { definePluginSettings, ui } from '@sabicord/api'
import {
	Page,
	Swatch,
	TableRadioGroup,
	TableRadioRow,
	TableRow,
	TableRowGroup,
	TableSliderRow,
	TableSwitchRow,
	Thumbnail,
} from '@sabicord/ui/components'
import type { SettingsProps, SettingsValues } from '@sabicord/api'

export const schema = definePluginSettings({
	showAvatar: { type: 'switch', label: 'Show avatar', default: true },
	showStatus: { type: 'switch', label: 'Show status', default: false },
	collapseWhileTyping: { type: 'switch', label: 'Collapse while typing', default: false },
	animate: { type: 'switch', label: 'Animate', default: true },
	background: {
		type: 'choice', label: 'Background', default: 'none',
		options: [{ label: 'None', value: 'none' }, { label: 'Colour', value: 'colour' }, { label: 'Image', value: 'image' }],
	},
	backgroundColour: { type: 'hidden', default: 0x5865f2 },
	backgroundImage: { type: 'hidden', default: '' },
	dim: { type: 'slider', label: 'Dim', default: 0.5, min: 0, max: 1, step: 0.05 },
	blur: { type: 'slider', label: 'Blur', default: 0, min: 0, max: 24, step: 1 },
})
export type Settings = SettingsValues<typeof schema>

// The chatbox is wide and short (about 6.7 to 1): the picture is cropped to that shape, no larger than this.
const imageSize = { maxWidth: 1200, maxHeight: 180 }

export default function SettingsComponent({ api: { settings, setSettings } }: SettingsProps<Settings>) {
	const pickColour = () =>
		ui.showColourPicker(settings.backgroundColour, backgroundColour =>
			setSettings({ background: 'colour', backgroundColour }),
		)

	const pickImage = () =>
		ui.pickImage(imageSize, path => {
			const old = settings.backgroundImage
			if (old) ui.deleteImage(old)
			setSettings({ background: 'image', backgroundImage: path })
		})

	const removeBackground = () => {
		if (settings.backgroundImage) ui.deleteImage(settings.backgroundImage)
		setSettings({ background: 'none', backgroundImage: '' })
	}

	return (
		<Page>
			<TableRowGroup title="Avatar" description="Your avatar at the left of the chatbox. Tap it for your profile, hold it for your status.">
				<TableSwitchRow
					label="Show avatar"
					value={settings.showAvatar}
					onValueChange={showAvatar => setSettings({ showAvatar })}
				/>
				<TableSwitchRow
					label="Show status"
					value={settings.showStatus}
					onValueChange={showStatus => setSettings({ showStatus })}
				/>
				<TableSwitchRow
					label="Collapse while typing"
					value={settings.collapseWhileTyping}
					onValueChange={collapseWhileTyping => setSettings({ collapseWhileTyping })}
				/>
				<TableSwitchRow
					label="Animate"
					subLabel="Fade the avatar out and back instead of switching at once"
					value={settings.animate}
					onValueChange={animate => setSettings({ animate })}
				/>
			</TableRowGroup>
			<TableRadioGroup
				title="Background"
				value={settings.background}
				onChange={background => {
					if (background === 'colour') pickColour()
					else if (background === 'image' && !settings.backgroundImage) pickImage()
					else setSettings({ background })
				}}
			>
				<TableRadioRow label="None" value="none" />
				<TableRadioRow label="Colour" value="colour" />
				<TableRadioRow label="Image" value="image" />
			</TableRadioGroup>
			<TableRowGroup>
				<TableRow
					label="Colour"
					subLabel="Pick a colour"
					trailing={<Swatch colour={settings.backgroundColour} dimmed={settings.background !== 'colour'} />}
					onPress={pickColour}
				/>
				<TableRow
					label="Image"
					subLabel="Choose a picture from your gallery"
					trailing={
						settings.backgroundImage ? (
							<Thumbnail uri={settings.backgroundImage} dimmed={settings.background !== 'image'} />
						) : undefined
					}
					onPress={pickImage}
				/>
				{settings.background !== 'none' && (
					<TableRow label="Remove background" variant="danger" onPress={removeBackground} />
				)}
			</TableRowGroup>
			{settings.background !== 'none' && (
				<TableRowGroup title="Readability" description="Dim covers the background with the chatbox's own colour, so text stays easy to read.">
					<TableSliderRow
						label="Dim"
						value={settings.dim}
						min={0}
						max={1}
						step={0.05}
						onValueChange={dim => setSettings({ dim })}
					/>
					{settings.background === 'image' && (
						<TableSliderRow
							label="Blur"
							value={settings.blur}
							min={0}
							max={24}
							step={1}
							display="number"
							onValueChange={blur => setSettings({ blur })}
						/>
					)}
				</TableRowGroup>
			)}
		</Page>
	)
}
