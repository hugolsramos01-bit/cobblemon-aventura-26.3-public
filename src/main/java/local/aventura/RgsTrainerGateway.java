package local.aventura;

import java.lang.reflect.Method;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Only the external RCT boundary uses reflection; no copied RCT code or nested RCT JAR. */
public interface RgsTrainerGateway {
    Entity summon(ServerLevel level, ServerPlayer player, String trainerId, Vec3 position, UUID arena) throws Exception;
    boolean inBattle(Entity trainer) throws Exception;
    boolean finishedWith(Entity trainer, UUID player) throws Exception;
    boolean finished(Entity trainer) throws Exception;

    final class Rct implements RgsTrainerGateway {
        private final Class<?> trainerClass;
        private final Method trainerId, setTrainerId, battle, defeatedBy, victoriousAgainst, originPlayer, defeated, victorious;

        public Rct() throws ReflectiveOperationException {
            trainerClass = Class.forName("com.gitlab.srcmc.rctmod.world.entities.TrainerMob");
            trainerId = trainerClass.getMethod("getTrainerId");
            setTrainerId = trainerClass.getMethod("setTrainerId", String.class);
            battle = trainerClass.getMethod("isInBattle");
            defeatedBy = trainerClass.getMethod("wasDefeatedBy", UUID.class);
            victoriousAgainst = trainerClass.getMethod("wasVictoriousAgainst", UUID.class);
            originPlayer = trainerClass.getMethod("setOriginPlayer", UUID.class);
            defeated = trainerClass.getMethod("wasDefeated");
            victorious = trainerClass.getMethod("wasVictorious");
        }

        @Override public Entity summon(ServerLevel level, ServerPlayer player, String id, Vec3 pos, UUID arena) throws Exception {
            Entity entity = null;
            try {
                Object type = trainerClass.getMethod("getEntityType").invoke(null);
                Method create = type.getClass().getMethod("create", Level.class,
                        Class.forName("net.minecraft.world.entity.EntitySpawnReason"));
                @SuppressWarnings({"rawtypes", "unchecked"})
                Object commandSpawn = Enum.valueOf((Class)Class.forName("net.minecraft.world.entity.EntitySpawnReason"), "COMMAND");
                entity = (Entity)create.invoke(type, level, commandSpawn);
                if (entity == null) throw new IllegalStateException("RCT entity factory returned null");
                entity.setPos(pos);
                entity.addTag("aventura.rgs.trainer");
                entity.addTag("aventura.rgs.arena." + arena);
                if (!level.addFreshEntity(entity)) throw new IllegalStateException("Minecraft rejected the RCT trainer");
                setTrainerId.invoke(entity, id);
                entity.getClass().getMethod("setPersistent", boolean.class).invoke(entity, true);
                originPlayer.invoke(entity, player.getUUID());
                Object rct = Class.forName("com.gitlab.srcmc.rctmod.api.RCTMod").getMethod("getInstance").invoke(null);
                Object spawner = rct.getClass().getMethod("getTrainerSpawner").invoke(rct);
                spawner.getClass().getMethod("register", trainerClass).invoke(spawner, entity);
                if (!trainerClass.isInstance(entity) || !id.equals(trainerId.invoke(entity))
                        || !(entity instanceof Mob mob) || !mob.isPersistenceRequired() || !entity.shouldBeSaved()
                        || !BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString().equals("rctmod:trainer"))
                    throw new IllegalStateException("RCT summon receipt is invalid");
                if (!(boolean)spawner.getClass().getMethod("isRegistered", trainerClass).invoke(spawner, entity))
                    throw new IllegalStateException("Trainer was not registered with RCT");
                return entity;
            } catch (Exception ex) {
                if (entity != null && !entity.isRemoved()) entity.discard();
                if (ex instanceof java.lang.reflect.InvocationTargetException invocation && invocation.getCause() != null)
                    throw new IllegalStateException("RCT trainer API failed", invocation.getCause());
                throw ex;
            }
        }

        @Override public boolean inBattle(Entity trainer) throws Exception { return (boolean)battle.invoke(trainer); }
        @Override public boolean finishedWith(Entity trainer, UUID player) throws Exception {
            return (boolean)defeatedBy.invoke(trainer, player) || (boolean)victoriousAgainst.invoke(trainer, player);
        }
        @Override public boolean finished(Entity trainer) throws Exception {
            return (boolean)defeated.invoke(trainer) || (boolean)victorious.invoke(trainer);
        }
    }
}
