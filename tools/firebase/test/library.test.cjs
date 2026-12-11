const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { initializeTestEnvironment, assertFails, assertSucceeds } = require('@firebase/rules-unit-testing');
const { doc, setDoc, getDoc, deleteDoc, serverTimestamp, collection, getDocs, query, where, writeBatch } = require('firebase/firestore');
let environment;
const uid = `library-${Date.now()}`;
const scheduleUid = `${uid}-schedule`;
const statusUid = `${uid}-status`;
const word = () => ({ wordId: 'fish', english: 'fish', phonetic: '/fɪʃ/', meaning: 'cá',
  partOfSpeech: 'noun', exampleSentence: null, category: 'Objects', createdAt: 1, savedAt: 1,
  deleted: false, serverUpdatedAt: serverTimestamp() });
before(async () => {
  environment = await initializeTestEnvironment({ projectId: 'demo-vocablens', firestore: {
    host: '127.0.0.1', port: 8080, rules: fs.readFileSync(path.join(__dirname, '../../../firestore.rules'), 'utf8')
  }});
});

test('signed-in clients can query published practice lessons but cannot read drafts or edit the catalog', async () => {
  const publishedId = `${uid}-published`;
  const draftId = `${uid}-draft`;
  await environment.withSecurityRulesDisabled(async context => {
    const db = context.firestore();
    await setDoc(doc(db, 'lessons', publishedId), { published: true });
    await setDoc(doc(db, 'lessons', draftId), { published: false });
  });
  try {
    const signedIn = environment.authenticatedContext(uid).firestore();
    const guest = environment.unauthenticatedContext().firestore();
    const catalog = db => query(collection(db, 'lessons'), where('published', '==', true));
    const result = await assertSucceeds(getDocs(catalog(signedIn)));
    assert.ok(result.docs.some(lesson => lesson.id === publishedId));
    assert.ok(result.docs.every(lesson => lesson.id !== draftId));
    await assertFails(getDocs(catalog(guest)));
    await assertFails(getDocs(collection(signedIn, 'lessons')));
    await assertFails(getDoc(doc(signedIn, 'lessons', draftId)));
    await assertFails(setDoc(doc(signedIn, 'lessons', publishedId), { published: false }));
    await assertFails(deleteDoc(doc(signedIn, 'lessons', publishedId)));
  } finally {
    await environment.withSecurityRulesDisabled(async context => {
      const db = context.firestore();
      await deleteDoc(doc(db, 'lessons', publishedId));
      await deleteDoc(doc(db, 'lessons', draftId));
    });
  }
});
after(async () => {
  if (environment) {
    await environment.withSecurityRulesDisabled(async context => {
      const db = context.firestore();
      for (const [kind, id] of [['vocabulary','fish'], ['collections','animals'], ['items','membership']]) {
        await deleteDoc(doc(db, 'users', uid, kind, id));
      }
      for (const kind of ['vocabulary', 'reviewSchedules']) {
        await deleteDoc(doc(db, 'users', scheduleUid, kind, 'fish'));
      }
      for (const kind of ['vocabulary', 'reviewStatuses']) {
        await deleteDoc(doc(db, 'users', statusUid, kind, 'fish'));
      }
    });
    await environment.cleanup();
  }
});
test('starter decks are shared across signed-in accounts and writable only by admins', async () => {
  const published = `${uid}-starter`;
  const draft = `${uid}-draft`;
  const ref = (db, id) => doc(db, 'starterDecks', id);
  await environment.withSecurityRulesDisabled(async context => {
    const db = context.firestore();
    await setDoc(ref(db, published), { published: true });
    await setDoc(ref(db, draft), { published: false });
  });
  try {
    const catalog = db => query(collection(db, 'starterDecks'), where('published', '==', true));
    const own = environment.authenticatedContext(uid).firestore();
    const other = environment.authenticatedContext('other-user').firestore();
    const guest = environment.unauthenticatedContext().firestore();
    for (const db of [own, other]) {
      const result = await assertSucceeds(getDocs(catalog(db)));
      assert.ok(result.docs.some(deck => deck.id === published));
      assert.ok(result.docs.every(deck => deck.id !== draft));
    }
    await assertFails(getDocs(catalog(guest)));
    await assertFails(getDocs(collection(own, 'starterDecks')));
    await assertFails(getDoc(ref(own, draft)));
    await assertFails(setDoc(ref(own, published), { published: false }));
    await assertFails(deleteDoc(ref(other, published)));
  } finally {
    await environment.withSecurityRulesDisabled(async context => {
      const db = context.firestore();
      await deleteDoc(ref(db, published));
      await deleteDoc(ref(db, draft));
    });
  }
});
test('library is private to owner; validates words, collections and memberships; keeps deletion tombstones', async () => {
  const own = environment.authenticatedContext(uid).firestore();
  const other = environment.authenticatedContext('other-user').firestore();
  const guest = environment.unauthenticatedContext().firestore();
  const ref = db => doc(db, 'users', uid, 'vocabulary', 'fish');
  await assertSucceeds(setDoc(ref(own), word()));
  await assertSucceeds(getDoc(ref(own)));
  await assertFails(getDoc(ref(other)));
  await assertFails(getDoc(ref(guest)));
  await assertFails(getDocs(collection(other, 'users', uid, 'vocabulary')));
  await assertFails(setDoc(ref(other), word()));
  await assertFails(setDoc(ref(own), { ...word(), meaning: '' }));
  await assertFails(setDoc(ref(own), { ...word(), wordId: 'different-id' }));
  await assertFails(setDoc(ref(own), { ...word(), totalXp: 1000 }));
  await assertFails(deleteDoc(ref(own)));
  const group = doc(own, 'users', uid, 'collections', 'animals');
  await assertSucceeds(setDoc(group, { collectionId: 'animals', name: 'Animals', description: null,
    createdAt: 1, updatedAt: 1, deleted: false, serverUpdatedAt: serverTimestamp() }));
  const item = doc(own, 'users', uid, 'items', 'membership');
  await assertSucceeds(setDoc(item, { collectionId: 'animals', wordId: 'fish', addedAt: 1,
    deleted: false, serverUpdatedAt: serverTimestamp() }));
  await assertFails(setDoc(group, { collectionId: 'animals', name: 'x'.repeat(121), description: null,
    createdAt: 1, updatedAt: 1, deleted: false, serverUpdatedAt: serverTimestamp() }));
  await assertSucceeds(setDoc(ref(own), { wordId: 'fish', deleted: true, serverUpdatedAt: serverTimestamp() }));
  assert.equal((await getDoc(ref(own))).data().deleted, true);
  await assertSucceeds(setDoc(item, { collectionId: 'animals', wordId: 'fish', deleted: true, serverUpdatedAt: serverTimestamp() }));
  await assertSucceeds(setDoc(group, { collectionId: 'animals', deleted: true, serverUpdatedAt: serverTimestamp() }));
  await assertFails(setDoc(doc(own, 'leaderboard', uid), { totalXp: 1000 }));
});

test('review schedules are private and must match a currently saved word', async () => {
  const own = environment.authenticatedContext(scheduleUid).firestore();
  const other = environment.authenticatedContext('other-user').firestore();
  const guest = environment.unauthenticatedContext().firestore();
  const ref = db => doc(db, 'users', scheduleUid, 'reviewSchedules', 'fish');
  const wordRef = doc(own, 'users', scheduleUid, 'vocabulary', 'fish');
  const schedule = () => ({ wordId: 'fish', wordSavedAt: 1, reviewedAt: 2, nextReviewAt: 3,
    reviewIntervalDays: 1, deleted: false, serverUpdatedAt: serverTimestamp() });

  await assertFails(setDoc(ref(own), schedule()));
  await assertSucceeds(setDoc(wordRef, word()));
  await assertSucceeds(setDoc(ref(own), schedule()));
  await assertSucceeds(getDoc(ref(own)));
  await assertFails(getDoc(ref(other)));
  await assertFails(getDoc(ref(guest)));
  await assertFails(getDocs(collection(other, 'users', scheduleUid, 'reviewSchedules')));
  await assertFails(setDoc(ref(other), schedule()));
  await assertFails(setDoc(ref(own), { ...schedule(), reviewIntervalDays: 2 }));
  await assertFails(setDoc(ref(own), { ...schedule(), nextReviewAt: 1 }));
  await assertFails(setDoc(ref(own), { ...schedule(), wordSavedAt: 10 }));
  await assertFails(setDoc(ref(own), { ...schedule(), totalXp: 1000 }));
  await assertFails(deleteDoc(ref(own)));

  const deletion = writeBatch(own);
  const tombstone = { wordId: 'fish', deleted: true, serverUpdatedAt: serverTimestamp() };
  deletion.set(wordRef, tombstone);
  deletion.set(ref(own), tombstone);
  await assertSucceeds(deletion.commit());
  assert.equal((await getDoc(ref(own))).data().deleted, true);
  await assertFails(setDoc(ref(own), schedule()));
  await assertSucceeds(setDoc(wordRef, { ...word(), savedAt: 5 }));
  await assertFails(setDoc(ref(own), schedule()));
  await assertSucceeds(setDoc(ref(own), { ...schedule(), wordSavedAt: 5, reviewedAt: 6, nextReviewAt: 7 }));
});

test('review status remains private and cannot be overwritten by an older rating', async () => {
  const own = environment.authenticatedContext(statusUid).firestore();
  const other = environment.authenticatedContext('other-user').firestore();
  const guest = environment.unauthenticatedContext().firestore();
  const ref = db => doc(db, 'users', statusUid, 'reviewStatuses', 'fish');
  const wordRef = doc(own, 'users', statusUid, 'vocabulary', 'fish');
  const status = (reviewedAt, learningStatus) => ({
    wordId: 'fish', reviewedAt, learningStatus, serverUpdatedAt: serverTimestamp()
  });

  await assertFails(setDoc(ref(own), status(10, 'MASTERED')));
  await assertSucceeds(setDoc(wordRef, word()));
  await assertFails(setDoc(ref(own), status(10, 'NEW')));
  await assertSucceeds(setDoc(ref(own), status(10, 'MASTERED')));
  await assertFails(getDoc(ref(other)));
  await assertFails(getDoc(ref(guest)));
  await assertFails(setDoc(ref(other), status(11, 'LEARNING')));
  await assertFails(setDoc(ref(own), status(9, 'LEARNING')));
  await assertSucceeds(setDoc(ref(own), status(10, 'LEARNING')));
  await assertFails(setDoc(ref(own), status(10, 'MASTERED')));
  await assertSucceeds(setDoc(ref(own), status(11, 'MASTERED')));
  await assertFails(deleteDoc(ref(own)));

  await assertSucceeds(setDoc(wordRef, { wordId: 'fish', deleted: true, serverUpdatedAt: serverTimestamp() }));
  assert.equal((await getDoc(ref(own))).data().learningStatus, 'MASTERED');
  await assertSucceeds(setDoc(wordRef, { ...word(), savedAt: 12 }));
  assert.equal((await getDoc(ref(own))).data().reviewedAt, 11);
});
