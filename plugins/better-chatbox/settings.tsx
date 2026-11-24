import { ui } from '@sabicord/api'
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
} from '@sabicord/api/components'
import type { SettingsProps } from '@sabicord/api'

export interface Settings {
	showAvatar: boolean
	showStatus: boolean
	collapseWhileTyping: boolean
	animate: boolean
	background: 'none' | 'colour' | 'image'
	backgroundColour: number
	backgroundImage: string
	/** How much of the chatbox's own colour is drawn over the background. */
	dim: number
	blur: number
}

export const defaults: Settings = {
	showAvatar: true,
	showStatus: false,
	collapseWhileTyping: false,
	animate: true,
	background: 'none',
	backgroundColour: 0x5865f2,
	backgroundImage: '',
	dim: 0.5,
	blur: 0,
}

// The chatbox is wide and short (about 6.7 to 1): the picture is cropped to that shape, no larger than this.
const imageSize = { maxWidth: 1200, maxHeight: 180 }

export default function SettingsComponent({ api: { jsonStorage, plugin } }: SettingsProps<Settings>) {
	const settings = jsonStorage.get()

	const pickColour = () =>
		ui.showColourPicker(settings.backgroundColour, backgroundColour =>
			jsonStorage.set({ background: 'colour', backgroundColour }),
		)

	const pickImage = () =>
		ui.pickImage(imageSize, path => {
			const old = jsonStorage.get().backgroundImage
			if (old) ui.deleteImage(old)
			jsonStorage.set({ background: 'image', backgroundImage: path })
		})

	const removeBackground = () => {
		if (settings.backgroundImage) ui.deleteImage(settings.backgroundImage)
		jsonStorage.set({ background: 'none', backgroundImage: '' })
	}

	return (
		<Page>
			<TableRowGroup title="Avatar" description="Your avatar at the left of the chatbox. Tap it for your profile, hold it for your status.">
				<TableSwitchRow
					label="Show avatar"
					value={settings.showAvatar}
					onValueChange={showAvatar => jsonStorage.set({ showAvatar })}
				/>
				<TableSwitchRow
					label="Show status"
					value={settings.showStatus}
					onValueChange={showStatus => jsonStorage.set({ showStatus })}
				/>
				<TableSwitchRow
					label="Collapse while typing"
					value={settings.collapseWhileTyping}
					onValueChange={collapseWhileTyping => jsonStorage.set({ collapseWhileTyping })}
				/>
				<TableSwitchRow
					label="Animate"
					subLabel="Fade the avatar out and back instead of switching at once"
					value={settings.animate}
					onValueChange={animate => jsonStorage.set({ animate })}
				/>
			</TableRowGroup>
			<TableRadioGroup
				title="Background"
				value={settings.background}
				onChange={background => {
					if (background === 'colour') pickColour()
					else if (background === 'image' && !settings.backgroundImage) pickImage()
					else jsonStorage.set({ background })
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
						onValueChange={dim => jsonStorage.set({ dim })}
					/>
					{settings.background === 'image' && (
						<TableSliderRow
							label="Blur"
							value={settings.blur}
							min={0}
							max={24}
							step={1}
							display="number"
							onValueChange={blur => jsonStorage.set({ blur })}
						/>
					)}
				</TableRowGroup>
			)}
		</Page>
	)
}
