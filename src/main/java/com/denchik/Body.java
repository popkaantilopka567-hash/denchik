package com.denchik;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** Движения «как у игрока»: плавный взгляд, бег с прыжками, приседания, мелкие привычки. */
final class Body {
    private final DenchikEntity self;

    private Entity lookEntity;
    private Vec3 lookPoint;
    private int lookUntil;
    private int nextGlance;

    private Entity targetEntity;
    private Vec3 targetPoint;
    private int repathAt;
    private boolean run;

    private int crouchTime;
    private boolean playerWasNear;
    private int greetAt;

    Body(DenchikEntity self) {
        this.self = self;
    }

    void look(Entity target, int ticks) {
        lookEntity = target;
        lookPoint = null;
        lookUntil = self.tickCount + ticks;
    }

    void look(Vec3 point, int ticks) {
        lookEntity = null;
        lookPoint = point;
        lookUntil = self.tickCount + ticks;
    }

    /** Идти за кем-то. Путь пересчитывается не чаще двух раз в секунду, чтобы не дёргаться. */
    void go(Entity target, boolean running) {
        if (target != targetEntity || self.tickCount >= repathAt) {
            self.getNavigation().moveTo(target, 1.0);
            repathAt = self.tickCount + 10;
        }
        targetEntity = target;
        targetPoint = null;
        run = running;
    }

    /** Идти в точку. */
    void go(Vec3 point, boolean running) {
        boolean changed = targetPoint == null || targetPoint.distanceToSqr(point) > 1.0;
        if (changed || self.tickCount >= repathAt && self.getNavigation().isDone()) {
            self.getNavigation().moveTo(point.x, point.y, point.z, 1.0);
            repathAt = self.tickCount + 20;
        }
        targetEntity = null;
        targetPoint = point;
        run = running;
    }

    void stop() {
        self.getNavigation().stop();
        targetEntity = null;
        targetPoint = null;
        run = false;
    }

    /** Присесть несколько раз подряд, как игроки здороваются. */
    void crouch(int times) {
        crouchTime = times * 8;
    }

    void jump() {
        if (self.onGround()) self.getJumpControl().jump();
    }

    /** Вызывается каждый тик. */
    void tick(ServerLevel level) {
        Mood mood = DenchikMod.MEMORY.mood();
        boolean moving = !self.getNavigation().isDone();

        boolean sprint = run && moving && !self.isInWater() && mood != Mood.TIRED;
        if (self.isSprinting() != sprint) self.setSprinting(sprint);
        // на бегу иногда подпрыгивает
        if (sprint && self.tickCount % 12 == 0 && self.getRandom().nextInt(4) == 0) {
            Vec3 target = targetEntity != null ? targetEntity.position() : targetPoint;
            if (target != null && self.position().distanceToSqr(target) > 49.0) jump();
        }

        Player leader = self.leaderPlayer(level);
        boolean mirror = leader != null && !moving && leader.isShiftKeyDown() && self.distanceToSqr(leader) < 16.0;
        boolean down = mirror;
        if (crouchTime > 0) {
            crouchTime--;
            down = crouchTime / 4 % 2 == 1;
        }
        Pose pose = down && !sprint ? Pose.CROUCHING : Pose.STANDING;
        if (self.getPose() != pose) self.setPose(pose);

        Player near = level.getNearestPlayer(self, 5.0);
        if (near != null && !playerWasNear && self.tickCount >= greetAt && self.isFree()
                && (mood == Mood.PLEASED || mood == Mood.GRATEFUL || self.friendship(near) >= 30)) {
            greetAt = self.tickCount + 20 * 90;
            look(near, 40);
            crouch(2);
        }
        playerWasNear = near != null;

        if (self.tickCount < lookUntil) {
            if (lookEntity != null && lookEntity.isAlive()) {
                self.getLookControl().setLookAt(lookEntity.getX(), lookEntity.getEyeY(), lookEntity.getZ());
            } else if (lookPoint != null) {
                self.getLookControl().setLookAt(lookPoint.x, lookPoint.y, lookPoint.z);
            }
        } else if (self.tickCount >= nextGlance) {
            glance(level, mood, moving);
        }
    }

    /** Осмотреться: на игрока, туда же, куда он, по сторонам, под ноги. */
    private void glance(ServerLevel level, Mood mood, boolean moving) {
        var random = self.getRandom();
        int pause = mood == Mood.SCARED ? 10 + random.nextInt(20) : 30 + random.nextInt(60);
        int length = mood == Mood.SCARED ? 8 : 20 + random.nextInt(30);
        nextGlance = self.tickCount + length + pause;

        Player player = level.getNearestPlayer(self, 10.0);
        boolean avoid = mood == Mood.ANNOYED || mood == Mood.ANGRY;
        int roll = random.nextInt(100);
        if (moving) {
            // на ходу смотрит вперёд и лишь изредка косится на игрока
            if (player != null && !avoid && roll < 25) look(player, 15);
            return;
        }
        if (player != null && !avoid && roll < 40) {
            look(player, length);
        } else if (player != null && roll < 55) {
            look(player.pick(20.0, 1.0f, false).getLocation(), length);
        } else if (roll < 85 || !self.isFree()) {
            double angle = random.nextDouble() * Math.PI * 2;
            look(new Vec3(self.getX() + Math.cos(angle) * 6, self.getEyeY() + random.nextDouble() * 3 - 1.2,
                    self.getZ() + Math.sin(angle) * 6), length);
        } else if (roll < 90) {
            look(self.position().add(self.getLookAngle().x, 0.0, self.getLookAngle().z), length);
        } else if (roll < 95) {
            self.wave();
        } else if (mood == Mood.BORED || mood == Mood.PLEASED) {
            jump();
        } else {
            crouch(1);
        }
    }
}
