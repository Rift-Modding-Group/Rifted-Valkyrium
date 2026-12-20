package org.valkyrienskies.mixin.mod.bettercombat;

import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import org.jetbrains.annotations.NotNull;
import org.lwjgl.input.Keyboard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.client.EventsClient;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;

@Pseudo
@Mixin(targets = "bettercombat.mod.client.EventHandlersClient", remap = false)
public abstract class MixinEventHandlersClient {
    @Shadow
    public abstract boolean isMainhandAttackReady();

    @Inject(
            method = "onMouseEvent",
            at = @At(
                    value = "INVOKE",
                    target = "Lbettercombat/mod/client/EventHandlersClient;overwriteLeftClick(Z)Z"
            )
    )
    protected void tryOaringWithMouse(@NotNull MouseEvent event, @NotNull CallbackInfo callback) {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (this.isMainhandAttackReady() && minecraft.gameSettings.keyBindAttack.isActiveAndMatches(event.getButton() - 100)) {
            ValkyrienUtils.tryOaringShip(minecraft);
        }
    }

    @Inject(
            method = "onKeyEvent",
            at = @At(
                    value = "INVOKE",
                    target = "Lbettercombat/mod/client/EventHandlersClient;overwriteLeftClick(Z)Z"
            )
    )
    protected void tryOaringWithKeyboard(@NotNull InputEvent.KeyInputEvent event, @NotNull CallbackInfo callback) {
        if (!this.isMainhandAttackReady() || !Keyboard.getEventKeyState() || Keyboard.isRepeatEvent()) return;
        Minecraft minecraft = Minecraft.getMinecraft();
        int key = Keyboard.getEventKey();
        if (key == Keyboard.KEY_NONE) key = Keyboard.getEventCharacter() + 256;
        if (minecraft.gameSettings.keyBindAttack.isActiveAndMatches(key)) {
            ValkyrienUtils.tryOaringShip(minecraft);
        }
    }
}
