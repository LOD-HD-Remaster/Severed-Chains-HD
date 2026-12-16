(function () {
  const scenes = {
    queenfury: {
      before: 'assets/queenfury-before.jpg',
      after: 'assets/queenfury-after.jpg',
      caption: 'Queen Fury Party (Cut 212) — 4K Overworld Native PS1 vs. HD Remaster'
    },
    albert: {
      before: 'assets/albert-before.jpg',
      after: 'assets/albert-after.jpg',
      caption: 'Albert Dialogue (Cut 11) — 4K Overworld Native PS1 vs. HD Remaster'
    },
    'hellena-stairs': {
      before: 'assets/hellena-stairs-before.jpg',
      after: 'assets/hellena-stairs-after.jpg',
      caption: 'Hellena Prison Stairs (Cut 31) — 4K Overworld Native PS1 vs. HD Remaster'
    },
    'hellena-cavern': {
      before: 'assets/hellena-cavern-before.jpg',
      after: 'assets/hellena-cavern-after.jpg',
      caption: 'Hellena Prison Cavern (Cut 15) — 4K Overworld Native PS1 vs. HD Remaster'
    }
  };

  const stage = document.getElementById('compareStage');
  const imgBefore = document.getElementById('imgBefore');
  const imgAfter = document.getElementById('imgAfter');
  const captionEl = document.getElementById('sceneCaption');
  const tabs = Array.from(document.querySelectorAll('.scene-tab'));
  const presets = Array.from(document.querySelectorAll('.preset-btn'));

  let currentPos = 50;
  let dragging = false;

  function setPos(pct) {
    currentPos = Math.max(0, Math.min(100, pct));
    stage.style.setProperty('--pos', currentPos.toFixed(2) + '%');
    stage.setAttribute('aria-valuenow', String(Math.round(currentPos)));
    presets.forEach(function (btn) {
      const target = Number(btn.getAttribute('data-pos'));
      btn.classList.toggle('active', Math.abs(currentPos - target) < 2);
    });
  }

  function updateFromClientX(clientX) {
    const rect = stage.getBoundingClientRect();
    if (rect.width <= 0) return;
    const pct = ((clientX - rect.left) / rect.width) * 100;
    setPos(pct);
  }

  stage.addEventListener('pointerdown', function (e) {
    dragging = true;
    stage.setPointerCapture(e.pointerId);
    updateFromClientX(e.clientX);
  });

  stage.addEventListener('pointermove', function (e) {
    if (!dragging) return;
    updateFromClientX(e.clientX);
  });

  function stopDrag() {
    dragging = false;
  }
  stage.addEventListener('pointerup', stopDrag);
  stage.addEventListener('pointercancel', stopDrag);

  stage.addEventListener('keydown', function (e) {
    const step = e.shiftKey ? 10 : 3;
    if (e.key === 'ArrowLeft') {
      e.preventDefault();
      setPos(currentPos - step);
    } else if (e.key === 'ArrowRight') {
      e.preventDefault();
      setPos(currentPos + step);
    } else if (e.key === 'Home') {
      e.preventDefault();
      setPos(0);
    } else if (e.key === 'End') {
      e.preventDefault();
      setPos(100);
    }
  });

  tabs.forEach(function (tab) {
    tab.addEventListener('click', function () {
      const key = tab.getAttribute('data-scene');
      const scene = scenes[key];
      if (!scene) return;
      tabs.forEach(function (t) {
        const active = t === tab;
        t.classList.toggle('active', active);
        t.setAttribute('aria-selected', active ? 'true' : 'false');
      });
      imgBefore.src = scene.before;
      imgAfter.src = scene.after;
      captionEl.textContent = scene.caption;
      setPos(50);
    });
  });

  presets.forEach(function (btn) {
    btn.addEventListener('click', function () {
      setPos(Number(btn.getAttribute('data-pos')));
    });
  });

  setPos(50);
})();
