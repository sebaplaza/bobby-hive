package io.github.sebaplaza.bobbyhive;

import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Settings screen built with Cloth Config. Only HiveModMenu uses this class, after it checks Cloth Config is there. */
final class HiveConfigScreen {
    private HiveConfigScreen() {}

    static Screen create(Screen parent) {
        ConfigBuilder builder = ConfigBuilder.create()
                .setParentScreen(parent)
                .setTitle(Component.translatable("bobbyhive.config.title"))
                .setSavingRunnable(HiveConfig::save);
        ConfigEntryBuilder entries = builder.entryBuilder();
        ConfigCategory general = builder.getOrCreateCategory(Component.translatable("bobbyhive.config.general"));

        general.addEntry(entries.startBooleanToggle(Component.translatable("bobbyhive.config.enabled"), HiveConfig.enabled)
                .setDefaultValue(HiveConfig.DEFAULT_ENABLED)
                .setTooltip(Component.translatable("bobbyhive.config.enabled.tooltip"))
                .setSaveConsumer(v -> HiveConfig.enabled = v)
                .build());
        general.addEntry(entries.startIntSlider(Component.translatable("bobbyhive.config.radiusFactor"), HiveConfig.radiusFactor, 1, 4)
                .setDefaultValue(HiveConfig.DEFAULT_RADIUS_FACTOR)
                .setTooltip(Component.translatable("bobbyhive.config.radiusFactor.tooltip"))
                .setSaveConsumer(v -> HiveConfig.radiusFactor = v)
                .build());
        general.addEntry(entries.startIntField(Component.translatable("bobbyhive.config.sendRate"), HiveConfig.sendRate)
                .setMin(1).setMax(2000)
                .setDefaultValue(HiveConfig.DEFAULT_SEND_RATE)
                .setTooltip(Component.translatable("bobbyhive.config.sendRate.tooltip"))
                .setSaveConsumer(v -> HiveConfig.sendRate = v)
                .build());
        general.addEntry(entries.startIntField(Component.translatable("bobbyhive.config.shareRate"), HiveConfig.shareRate)
                .setMin(1).setMax(1000)
                .setDefaultValue(HiveConfig.DEFAULT_SHARE_RATE)
                .setTooltip(Component.translatable("bobbyhive.config.shareRate.tooltip"))
                .setSaveConsumer(v -> HiveConfig.shareRate = v)
                .build());
        return builder.build();
    }
}
