package dev.blockfolk.repository;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;

/**
 * Icons chosen for the groups of a browser whose groups exist only through the
 * {@code /} in their entries' names, such as location and scene groups. Keyed
 * by group path; stored as a numbered list under one section of the owner's
 * file.
 */
final class GroupIcons {

    private static final String SECTION = "group-icons";

    private final Map<String, ItemStack> icons = new LinkedHashMap<>();

    /** The icon chosen for a group, or {@code null} for the browser's default. */
    ItemStack get(String groupPath) {
        ItemStack icon = icons.get(groupPath);
        return icon == null ? null : icon.clone();
    }

    /** Sets a group's icon; {@code null} or air goes back to the default. */
    void set(String groupPath, ItemStack icon) {
        if (icon == null || icon.getType().isAir()) {
            icons.remove(groupPath);
            return;
        }
        ItemStack copy = icon.clone();
        copy.setAmount(1);
        icons.put(groupPath, copy);
    }

    void load(ConfigurationSection configuration) {
        icons.clear();
        ConfigurationSection root = configuration.getConfigurationSection(SECTION);
        if (root == null)
            return;
        for (String storedKey : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(storedKey);
            if (section == null)
                continue;
            String group = section.getString("group");
            ItemStack icon = section.getItemStack("icon");
            if (group != null && !group.isBlank() && icon != null && !icon.getType().isAir())
                icons.put(group, icon);
        }
    }

    /** Writes the icons, first dropping those of groups that no longer exist. */
    void write(ConfigurationSection configuration, Predicate<String> groupExists) {
        icons.keySet().removeIf(groupExists.negate());
        if (icons.isEmpty())
            return;
        ConfigurationSection root = configuration.createSection(SECTION);
        int index = 0;
        for (Map.Entry<String, ItemStack> entry : icons.entrySet()) {
            ConfigurationSection section = root.createSection(Integer.toString(index++));
            section.set("group", entry.getKey());
            section.set("icon", entry.getValue());
        }
    }
}
