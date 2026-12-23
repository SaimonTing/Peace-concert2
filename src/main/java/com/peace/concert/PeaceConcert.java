package com.peace.concert;

import de.maxhenkel.voicechat.api.BukkitVoicechatService;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.audiochannel.LocationalAudioChannel;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public class PeaceConcert extends JavaPlugin implements Listener {

    static class Box {
        final Set<String> speakers = new LinkedHashSet<>();
        String file;   // box er vitore thaka disc
        String title;
        Playback playback;
        int request;   // purono load cancel korar jonno
    }

    private final Voice voice = new Voice();
    private final Map<String, Box> boxes = new HashMap<>();
    private final Set<String> speakers = new HashSet<>();
    private final Map<UUID, String> selected = new HashMap<>();
    private NamespacedKey typeKey, fileKey, titleKey;
    private Path music;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        typeKey = new NamespacedKey(this, "type");
        fileKey = new NamespacedKey(this, "file");
        titleKey = new NamespacedKey(this, "title");
        music = getDataFolder().toPath().resolve("music");
        try {
            Files.createDirectories(music);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        BukkitVoicechatService service = getServer().getServicesManager().load(BukkitVoicechatService.class);
        if (service == null) {
            getLogger().severe("Simple Voice Chat pawa jayni");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service.registerPlugin(voice);
        getServer().getPluginManager().registerEvents(this, this);
        loadData();
    }

    @Override
    public void onDisable() {
        boxes.values().forEach(this::stop);
    }

    // ---------- commands ----------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player) || args.length == 0) return false;
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "musicbox" -> give(player, item(Material.JUKEBOX, "musicbox", "Music Box"));
            case "speaker" -> give(player, item(Material.NOTE_BLOCK, "speaker", "Concert Speaker"));
            case "wire" -> give(player, item(Material.STRING, "wire", "Concert Wire"));
            case "disc" -> {
                if (args.length < 2) {
                    say(player, "/concert disc <song.mp3 ba direct URL> [name]");
                    return true;
                }
                String source = args[1];
                String title = args.length > 2 ? String.join(" ", Arrays.copyOfRange(args, 2, args.length)) : null;
                if (source.startsWith("http://") || source.startsWith("https://")) {
                    String file = UUID.nameUUIDFromBytes(source.getBytes()) + ".mp3";
                    long max = getConfig().getLong("max-download-mb", 30) * 1024 * 1024;
                    say(player, "Download hocche...");
                    getServer().getAsyncScheduler().runNow(this, task -> {
                        try {
                            Audio.download(source, music.resolve(file), max);
                            sync(() -> give(player, disc(file, title != null ? title : "Custom Song")));
                        } catch (Exception e) {
                            sync(() -> say(player, "Download hoyni: " + e.getMessage()));
                        }
                    });
                } else {
                    Path path = music.resolve(source).normalize();
                    if (!path.startsWith(music) || !Files.isRegularFile(path) || !source.toLowerCase().endsWith(".mp3")) {
                        say(player, "plugins/PeaceConcert/music/ folder e ei MP3 nei");
                        return true;
                    }
                    give(player, disc(source, title != null ? title : source));
                }
            }
            default -> { return false; }
        }
        return true;
    }

    private ItemStack item(Material material, String type, String name) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.itemName(Component.text(name));
        meta.getPersistentDataContainer().set(typeKey, PersistentDataType.STRING, type);
        stack.setItemMeta(meta);
        return stack;
    }

    private ItemStack disc(String file, String title) {
        ItemStack stack = item(Material.MUSIC_DISC_13, "disc", "Disc: " + title);
        ItemMeta meta = stack.getItemMeta();
        meta.getPersistentDataContainer().set(fileKey, PersistentDataType.STRING, file);
        meta.getPersistentDataContainer().set(titleKey, PersistentDataType.STRING, title);
        stack.setItemMeta(meta);
        return stack;
    }

    private String type(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) return null;
        return stack.getItemMeta().getPersistentDataContainer().get(typeKey, PersistentDataType.STRING);
    }

    // ---------- block events ----------

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        String type = type(e.getItemInHand());
        String key = key(e.getBlock());
        if ("musicbox".equals(type)) boxes.put(key, new Box());
        else if ("speaker".equals(type)) speakers.add(key);
        else return;
        saveData();
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        Block block = e.getClickedBlock();
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || block == null) {
            if ("wire".equals(type(e.getItem()))) e.setCancelled(true);
            return;
        }
        String key = key(block);
        Box box = boxes.get(key);
        boolean speaker = speakers.contains(key);
        String held = type(e.getItem());
        if (box == null && !speaker) {
            // wire mati te bosbe na, custom disc sadharon jukebox e dhukbe na
            if ("wire".equals(held) || ("disc".equals(held) && block.getType() == Material.JUKEBOX)) e.setCancelled(true);
            return;
        }
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player player = e.getPlayer();
        if (!player.hasPermission("peaceconcert.admin")) return;

        if ("wire".equals(held)) {
            if (box != null) {
                selected.put(player.getUniqueId(), key);
                say(player, "Music box select holo. Connected speaker: " + box.speakers.size());
                return;
            }
            Box target = boxes.get(selected.get(player.getUniqueId()));
            if (target == null) {
                say(player, "Age wire diye music box e click korun");
                return;
            }
            if (!selected.get(player.getUniqueId()).split(",")[0].equals(block.getWorld().getName())) {
                say(player, "Speaker ar box eki world e hote hobe");
                return;
            }
            boxes.values().forEach(b -> b.speakers.remove(key)); // ek speaker, ek box
            target.speakers.add(key);
            saveData();
            say(player, "Connected! Speaker: " + target.speakers.size()
                    + (target.playback != null ? " (porer bar play korle bajbe)" : ""));
        } else if (box != null) {
            if ("disc".equals(held) && box.file == null) {
                var data = e.getItem().getItemMeta().getPersistentDataContainer();
                box.file = data.get(fileKey, PersistentDataType.STRING);
                box.title = data.get(titleKey, PersistentDataType.STRING);
                e.getItem().setAmount(e.getItem().getAmount() - 1);
                saveData();
                play(key, box, player);
            } else if (box.file != null) {
                eject(key, box);
                saveData();
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onNote(NotePlayEvent e) {
        if (speakers.contains(key(e.getBlock()))) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        String key = key(e.getBlock());
        ItemStack drop;
        Box box = boxes.get(key);
        if (box != null) {
            if (box.file != null) eject(key, box);
            boxes.remove(key);
            drop = item(Material.JUKEBOX, "musicbox", "Music Box");
        } else if (speakers.remove(key)) {
            boxes.values().forEach(b -> b.speakers.remove(key));
            drop = item(Material.NOTE_BLOCK, "speaker", "Concert Speaker");
        } else return;
        e.setDropItems(false);
        if (e.getPlayer().getGameMode() != GameMode.CREATIVE)
            e.getBlock().getWorld().dropItemNaturally(e.getBlock().getLocation(), drop);
        saveData();
    }

    private boolean tracked(Block block) {
        String key = key(block);
        return boxes.containsKey(key) || speakers.contains(key);
    }

    @EventHandler public void onEntityExplode(EntityExplodeEvent e) { e.blockList().removeIf(this::tracked); }
    @EventHandler public void onBlockExplode(BlockExplodeEvent e) { e.blockList().removeIf(this::tracked); }
    @EventHandler public void onBurn(BlockBurnEvent e) { if (tracked(e.getBlock())) e.setCancelled(true); }
    @EventHandler public void onPush(BlockPistonExtendEvent e) { if (e.getBlocks().stream().anyMatch(this::tracked)) e.setCancelled(true); }
    @EventHandler public void onPull(BlockPistonRetractEvent e) { if (e.getBlocks().stream().anyMatch(this::tracked)) e.setCancelled(true); }

    @EventHandler
    public void onHopper(InventoryMoveItemEvent e) {
        Location to = e.getDestination().getLocation();
        if (to != null && boxes.containsKey(key(to.getBlock()))) e.setCancelled(true);
    }

    // ---------- playback ----------

    private void play(String key, Box box, Player player) {
        VoicechatServerApi api = voice.api;
        if (api == null) {
            say(player, "Voice chat ekhono ready na, disc ber kore abar din");
            return;
        }
        stop(box);
        int request = box.request;
        Path file = music.resolve(box.file);
        say(player, "Gaan load hocche...");
        getServer().getAsyncScheduler().runNow(this, task -> {
            try {
                short[] pcm = Audio.load(file);
                sync(() -> {
                    if (boxes.get(key) == box && box.request == request) start(api, key, box, pcm);
                });
            } catch (Exception e) {
                sync(() -> say(player, "Bajano gelo na: " + e.getMessage()));
            }
        });
    }

    private void start(VoicechatServerApi api, String key, Box box, short[] pcm) {
        Playback playback = new Playback(api.createEncoder(), pcm, () -> sync(() -> box.playback = null));
        List<String> outputs = new ArrayList<>(box.speakers);
        outputs.add(key);
        float range = (float) getConfig().getDouble("range", 32);
        for (String output : outputs) {
            String[] p = output.split(",");
            World world = Bukkit.getWorld(p[0]);
            if (world == null) continue;
            LocationalAudioChannel channel = api.createLocationalAudioChannel(
                    UUID.randomUUID(),
                    api.fromServerLevel(world),
                    api.createPosition(Integer.parseInt(p[1]) + 0.5, Integer.parseInt(p[2]) + 0.5, Integer.parseInt(p[3]) + 0.5));
            if (channel == null) continue;
            channel.setDistance(range);
            playback.channels.add(channel);
        }
        box.playback = playback;
        playback.start();
    }

    private void stop(Box box) {
        box.request++;
        if (box.playback != null) box.playback.stop();
        box.playback = null;
    }

    private void eject(String key, Box box) {
        stop(box);
        String[] p = key.split(",");
        World world = Bukkit.getWorld(p[0]);
        if (world != null) {
            Location at = new Location(world, Integer.parseInt(p[1]) + 0.5, Integer.parseInt(p[2]) + 1.2, Integer.parseInt(p[3]) + 0.5);
            world.dropItemNaturally(at, disc(box.file, box.title));
        }
        box.file = null;
        box.title = null;
    }

    // ---------- helpers ----------

    private static String key(Block b) {
        return b.getWorld().getName() + "," + b.getX() + "," + b.getY() + "," + b.getZ();
    }

    private void give(Player player, ItemStack stack) {
        player.getInventory().addItem(stack).values()
                .forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
    }

    private void say(Player player, String message) {
        player.sendMessage(Component.text("[Peace Concert] " + message));
    }

    private void sync(Runnable runnable) {
        if (isEnabled()) getServer().getScheduler().runTask(this, runnable);
    }

    private void loadData() {
        YamlConfiguration data = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "data.yml"));
        speakers.addAll(data.getStringList("speakers"));
        ConfigurationSection section = data.getConfigurationSection("boxes");
        if (section == null) return;
        for (String key : section.getKeys(false)) {
            Box box = new Box();
            box.speakers.addAll(section.getStringList(key + ".speakers"));
            box.file = section.getString(key + ".file");
            box.title = section.getString(key + ".title");
            boxes.put(key, box);
        }
    }

    private void saveData() {
        YamlConfiguration data = new YamlConfiguration();
        data.options().pathSeparator('/'); // world name e dot thakle jeno na bhange
        data.set("speakers", new ArrayList<>(speakers));
        boxes.forEach((key, box) -> {
            data.set("boxes/" + key + "/speakers", new ArrayList<>(box.speakers));
            data.set("boxes/" + key + "/file", box.file);
            data.set("boxes/" + key + "/title", box.title);
        });
        try {
            data.save(new File(getDataFolder(), "data.yml"));
        } catch (IOException e) {
            getLogger().warning("data.yml save hoyni: " + e.getMessage());
        }
    }
}
