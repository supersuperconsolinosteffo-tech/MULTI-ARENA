package dev.maceroulette.command;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.game.Arena;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** {@code /swap} - the one-use swap of the arena the player belongs to. */
public final class SwapCommand implements CommandExecutor {

    private final MaceRoulettePlugin plugin;

    public SwapCommand(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("arena.console-setter"));
            return true;
        }
        if (!player.hasPermission("maceroulette.swap")) {
            sender.sendMessage(plugin.messages().prefixed("admin.no-permission"));
            return true;
        }
        Arena arena = plugin.arenas().arenaOf(player).orElse(null);
        if (arena == null) {
            sender.sendMessage(plugin.messages().prefixed("swap.not-participant"));
            return true;
        }
        arena.swaps().requestSwap(player);
        return true;
    }
}
