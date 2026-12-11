import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpTestingController, TestRequest } from '@angular/common/http/testing';
import { MatDialogRef } from '@angular/material/dialog';
import { MatSnackBar } from '@angular/material/snack-bar';
import { TranslateService } from '@ngx-translate/core';
import { of } from 'rxjs';
import { SessionFormComponent } from './session-form.component';
import { SummaryDialogComponent } from '../../summary-dialog/summary-dialog.component';
import { setupComponentTestBed } from '../../../../testing/setup';
import { aGroup, aTeacher } from '../../../../testing/fixtures';
import { API_BASE_URL } from '../../../api-base-url';
import frTranslations from '../../../../assets/i18n/fr.json';

describe('SessionFormComponent', () => {
  let component: SessionFormComponent;
  let fixture: ComponentFixture<SessionFormComponent>;

  beforeEach(async () => {
    await setupComponentTestBed(SessionFormComponent);
    fixture = TestBed.createComponent(SessionFormComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('refuse un formulaire vide : titre, type, horaires et rattachements sont requis', () => {
    expect(component.sessionForm.valid).toBeFalse();
    expect(component.sessionForm.get('sessionDetails.title')?.hasError('required')).toBeTrue();
    expect(component.sessionForm.get('sessionDetails.sessionType')?.hasError('required')).toBeTrue();
    expect(component.sessionForm.get('sessionTiming.sessionDateStart')?.hasError('required')).toBeTrue();
    expect(component.sessionForm.get('identifiers.groupId')?.hasError('required')).toBeTrue();
    expect(component.sessionForm.get('identifiers.roomId')?.hasError('required')).toBeTrue();
    expect(component.sessionForm.get('identifiers.teacherId')?.hasError('required')).toBeTrue();
  });

  it('propose les sept jours de la semaine et les cinq types de séance', () => {
    expect(component.weekDays.map(d => d.value))
      .toEqual(['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY']);
    expect(component.sessionTypes.map(t => t.value))
      .toEqual(['COURS', 'EXERCICES', 'EXAMEN', 'REVISION', 'AUTRE']);
  });

  it('la répétition est désactivée par défaut, conflits ignorés', () => {
    expect(component.sessionForm.get('recurrence.enabled')?.value).toBeFalse();
    expect(component.sessionForm.get('recurrence.skipConflicts')?.value).toBeTrue();
    expect(component.selectedDays).toEqual([]);
    // Français par défaut : pas de notion AM/PM.
    expect(component.timeFormat).toBe(24);
  });

  /**
   * Enregistrement d'une séance à l'unité, groupe sans série (le cas signalé).
   *
   * <p>Le navigateur créait lui-même la série par {@code POST /api/series}, sans nom : le
   * serveur refusait (400 « Name is required »), la requête n'avait aucun traitement d'erreur,
   * et l'écran ne montrait rien. La séance doit partir seule : le serveur choisit et nomme la
   * série. Un refus du serveur doit s'afficher.</p>
   */
  describe('enregistrement d\'une séance à l\'unité', () => {
    const group = aGroup({ id: 4, name: 'Math 3AS', teacherId: 1, sessionNumberPerSerie: 2 });
    let httpMock: HttpTestingController;
    let snackOpen: jasmine.Spy;

    beforeEach(() => {
      const translate = TestBed.inject(TranslateService);
      translate.setTranslation('fr', frTranslations);
      translate.use('fr');
      httpMock = TestBed.inject(HttpTestingController);
      snackOpen = spyOn(fixture.debugElement.injector.get(MatSnackBar), 'open');
      // Récapitulatif confirmé.
      spyOn(component.dialog, 'open').and.returnValue(
        { afterClosed: () => of(true) } as unknown as MatDialogRef<SummaryDialogComponent>);

      httpMock.expectOne(`${API_BASE_URL}/api/teachers`).flush([aTeacher({ id: 1 })]);
      httpMock.expectOne(`${API_BASE_URL}/api/groups`).flush([group]);
      httpMock.expectOne(`${API_BASE_URL}/api/rooms`).flush([{ id: 1, name: 'Salle 1', capacity: 20 }]);

      component.sessionForm.patchValue({
        sessionDetails: { title: 'Séance du lundi', description: '', sessionType: 'COURS' },
        sessionTiming: {
          sessionDateStart: new Date(2026, 11, 14),
          sessionDateEnd: new Date(2026, 11, 14),
          sessionTimeStart: '16:00',
          sessionTimeEnd: '18:00'
        },
        identifiers: { groupId: 4, roomId: 1, teacherId: 1 }
      });
      expect(component.sessionForm.valid).toBeTrue();
    });

    it('envoie la seule requête POST /api/sessions, sans série : aucune série créée par le navigateur', () => {
      component.onSubmit();

      const post = httpMock.expectOne({ method: 'POST', url: `${API_BASE_URL}/api/sessions` });
      expect(post.request.body.groupId).toBe(4);
      expect('sessionSeriesId' in post.request.body).toBeFalse();
      httpMock.expectNone(req => req.url.includes('/api/series'));
      httpMock.expectNone(req => req.url.endsWith('/api/groups/4'));

      post.flush({ id: 10, sessionSeriesId: 1, seriesName: 'Math 3AS - 12-2026-001' });

      expect(snackOpen).toHaveBeenCalledWith(
        frTranslations.sessionForm.messages.created, frTranslations.common.ok, jasmine.any(Object));
      httpMock.verify();
    });

    it('affiche « Erreur lors de l\'enregistrement de la séance. » quand le serveur refuse', () => {
      component.onSubmit();

      // Répond à tout ce que l'écran envoie, quel que soit l'enchaînement : les lectures
      // aboutissent, toute écriture est refusée comme le serveur l'a fait chez l'utilisateur.
      for (let round = 0; round < 4; round++) {
        httpMock.match(() => true).forEach((req: TestRequest) => {
          if (req.request.method === 'POST') {
            req.flush({ status: 'BAD_REQUEST', message: 'Name is required', errorCode: 'VALIDATION_ERROR' },
              { status: 400, statusText: 'Bad Request' });
          } else if (req.request.url.endsWith('/api/groups/4')) {
            req.flush(group);
          } else {
            req.flush([]);
          }
        });
      }

      expect(snackOpen).toHaveBeenCalledWith(
        frTranslations.sessionForm.messages.saveError,
        frTranslations.common.ok,
        jasmine.objectContaining({ panelClass: ['snack-bar-error'] }));
    });
  });
});
