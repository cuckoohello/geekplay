package com.geekplay.ui.host

import android.content.Context
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsChange
import com.geekplay.projection.ProtocolSettingsKey
import com.geekplay.projection.ProtocolSettingsValue
import java.util.Collections

enum class HostProtocolSettingsSection {
    DRIVING,
    LOCATION,
    DISPLAY,
    DISPLAY_LAYOUT,
    AUDIO,
    AUDIO_OUTPUT,
    IDENTITY,
    DIAGNOSTICS,
    ADVANCED,
}

data class HostProtocolSettingsOptions(
    val includeAdvancedCodec: Boolean = false,
    val includeAdvancedAudioMapping: Boolean = false,
)

class HostProtocolSettingsScreenModel(
    groups: List<HostProtocolSettingsGroupModel>,
) {
    val groups: List<HostProtocolSettingsGroupModel> =
        Collections.unmodifiableList(ArrayList(groups))

    companion object {
        val EMPTY = HostProtocolSettingsScreenModel(emptyList())
    }
}

class HostProtocolSettingsGroupModel(
    val title: String,
    val description: String? = null,
    items: List<HostProtocolSettingsItemModel>,
    val topMarginDp: Int = 0,
) {
    val items: List<HostProtocolSettingsItemModel> =
        Collections.unmodifiableList(ArrayList(items))
}

sealed interface HostProtocolSettingsItemModel {
    val topMarginDp: Int

    data class Toggle(
        val label: String,
        val description: String,
        val checked: Boolean,
        val onChanged: (Boolean) -> Unit,
        override val topMarginDp: Int = 0,
    ) : HostProtocolSettingsItemModel

    class Dropdown(
        val label: String,
        options: List<String>,
        val selectedIndex: Int,
        val onSelected: (Int) -> Unit,
        override val topMarginDp: Int = 0,
        val description: String? = null,
        val dynamicDescriptionId: String? = null,
    ) : HostProtocolSettingsItemModel {
        val options: List<String> = Collections.unmodifiableList(ArrayList(options))
        init {
            require(options.isNotEmpty()) { "Dropdown settings require options" }
            require(selectedIndex in options.indices) { "Dropdown selection must reference an option" }
            require(dynamicDescriptionId == null || dynamicDescriptionId.isNotBlank()) {
                "Dropdown description ID must not be blank"
            }
        }
    }

    class Segmented(
        val label: String,
        options: List<HostProtocolSettingsChoiceModel>,
        val selectedIndex: Int,
        val onSelected: (Int) -> Unit,
        override val topMarginDp: Int = 0,
    ) : HostProtocolSettingsItemModel {
        val options: List<HostProtocolSettingsChoiceModel> =
            Collections.unmodifiableList(ArrayList(options))

        init {
            require(options.isNotEmpty()) { "Segmented settings require options" }
            require(selectedIndex in options.indices) {
                "Segmented selected index must reference an option"
            }
        }
    }

    class Slider(
        val label: String,
        values: List<Int>,
        val selected: Int,
        val valueLabel: (Int) -> String,
        val onSelected: (Int) -> Unit,
        override val topMarginDp: Int = 0,
    ) : HostProtocolSettingsItemModel {
        val values: List<Int> =
            Collections.unmodifiableList(ArrayList(values))

        init {
            require(values.isNotEmpty()) { "Slider settings require values" }
            require(selected in values) { "Slider selection must reference a value" }
        }
    }

    data class Input(
        val label: String,
        val value: String,
        val onChanged: (String) -> Unit,
        override val topMarginDp: Int = 0,
    ) : HostProtocolSettingsItemModel

    data class Status(
        val title: String,
        val value: String,
        val attention: Boolean = false,
        val dynamicId: String? = null,
        override val topMarginDp: Int = 0,
    ) : HostProtocolSettingsItemModel {
        init {
            require(dynamicId == null || dynamicId.isNotBlank()) {
                "Dynamic protocol settings item ID must not be blank"
            }
        }
    }

    data class Text(
        val value: String,
        val style: HostProtocolSettingsTextStyle =
            HostProtocolSettingsTextStyle.SECONDARY,
        val sizeSp: Float = 13f,
        val bold: Boolean = false,
        override val topMarginDp: Int = 0,
    ) : HostProtocolSettingsItemModel

    data class Action(
        val model: HostProtocolSettingsActionModel,
        override val topMarginDp: Int = 0,
    ) : HostProtocolSettingsItemModel

    class ActionGroup(
        actions: List<HostProtocolSettingsActionModel>,
        val orientation: HostProtocolSettingsActionOrientation,
        override val topMarginDp: Int = 0,
    ) : HostProtocolSettingsItemModel {
        val actions: List<HostProtocolSettingsActionModel> =
            Collections.unmodifiableList(ArrayList(actions))

        init {
            require(actions.isNotEmpty()) { "Action groups require actions" }
        }
    }

    data class MicrophoneMeter(
        val state: HostMicrophoneTestUiState,
        override val topMarginDp: Int = 0,
    ) : HostProtocolSettingsItemModel

    class ArtworkEditor(
        artwork: ByteArray?,
        val editable: Boolean,
        val chooseAction: HostProtocolSettingsActionModel,
        val resetAction: HostProtocolSettingsActionModel,
        override val topMarginDp: Int = 0,
        val label: String = "",
    ) : HostProtocolSettingsItemModel {
        private val artworkSnapshot = artwork?.copyOf()

        fun artworkBytes(): ByteArray? = artworkSnapshot?.copyOf()
    }
}

data class HostProtocolSettingsChoiceModel(
    val label: String,
    val enabled: Boolean = true,
)

data class HostProtocolSettingsActionModel(
    val label: String,
    val primary: Boolean = false,
    val danger: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
    val buttonLabel: String? = null,
    val description: String? = null,
)

enum class HostProtocolSettingsActionOrientation {
    HORIZONTAL_EQUAL,
    VERTICAL,
}

enum class HostProtocolSettingsTextStyle {
    PRIMARY,
    SECONDARY,
    WARNING,
}

interface HostProtocolSettingsContribution {
    val protocolId: ProtocolId

    /** Declares which sections this protocol can render without building a page model. */
    fun supports(section: HostProtocolSettingsSection): Boolean = true

    fun build(
        section: HostProtocolSettingsSection,
        environment: HostProtocolSettingsEnvironment,
    ): HostProtocolSettingsScreenModel
}

class HostProtocolSettingsContributionCatalog(
    contributions: List<HostProtocolSettingsContribution>,
) {
    val contributions: List<HostProtocolSettingsContribution> =
        Collections.unmodifiableList(ArrayList(contributions))
    private val byProtocol =
        this.contributions.associateBy(HostProtocolSettingsContribution::protocolId)

    init {
        require(byProtocol.size == this.contributions.size) {
            "Duplicate protocol settings contribution"
        }
    }

    fun find(protocolId: ProtocolId): HostProtocolSettingsContribution? =
        byProtocol[protocolId]

    companion object {
        val EMPTY = HostProtocolSettingsContributionCatalog(emptyList())
    }
}

class HostProtocolSettingsEnvironment(
    val context: Context,
    private val stateProvider: () -> HostSettingsUiState,
    private val onProtocolSettingsChanged: (ProtocolSettingsChange<*>) -> Unit,
    val onCommand: (HostProtocolCommand) -> Unit,
    val options: HostProtocolSettingsOptions,
) {
    val state: HostSettingsUiState
        get() = stateProvider()

    fun <State : HostProtocolSettingsUiState> uiState(
        expectedType: Class<State>,
    ): State? = expectedType.castOrNull(stateProvider().protocolUiState)

    fun <Value : ProtocolSettingsValue> change(
        key: ProtocolSettingsKey<Value>,
        transform: (Value) -> Value,
    ) {
        val current = stateProvider().protocolSettings.require(key)
        onProtocolSettingsChanged(ProtocolSettingsChange(key, transform(current)))
    }

    private fun <State : HostProtocolSettingsUiState> Class<State>.castOrNull(
        value: HostProtocolSettingsUiState,
    ): State? = if (isInstance(value)) cast(value) else null
}
